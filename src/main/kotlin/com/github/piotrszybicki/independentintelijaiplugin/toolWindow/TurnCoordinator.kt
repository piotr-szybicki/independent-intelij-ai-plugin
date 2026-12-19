package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgent
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentEndpoint
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentUsage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ReasoningOptions
import com.github.piotrszybicki.independentintelijaiplugin.logging.TempoTraceExporter
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState
import com.github.piotrszybicki.independentintelijaiplugin.tools.AskTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.SummarizeTool
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.util.concurrent.CompletableFuture

internal class TurnCoordinator(
    private val project: Project,
    private val agent: AICodingAgent,
    private val ledger: TranscriptLedger,
    private val askTool: AskTool?,
    private val summarizeTool: SummarizeTool?,
    private val resolveTools: () -> List<AICodingAgentTool>,
    private val currentSession: () -> ConversationSession,
    private val providerBar: ProviderBar,
    private val onPendingApprovalsChanged: (Int, String?) -> Unit,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onBusyChanged(busy: Boolean)

        fun onUsageAdded(reported: AICodingAgentUsage)

        fun onContextUpdated(
            usedTokens: Int,
            windowTokens: Int,
        )

        fun saveCurrentChat(active: Boolean = true)
    }

    private val log = Logger.getInstance(TurnCoordinator::class.java)
    private var activeTurn: ActiveTurnState? = null

    val approvalBroker: ApprovalBroker =
        ChatApprovalBroker(
            project = project,
            ledger = ledger,
            approvalState = { currentSession().approvalState },
            isCurrentChat = { chatId -> currentSession().id == chatId },
            registerPending = { chatId, approvalId, future ->
                val running = activeTurn
                if (running == null || running.cancelled.get() || running.chatId != chatId) {
                    false
                } else {
                    running.pendingApprovals[approvalId] = ActiveTurnState.PendingApproval(future)
                    true
                }
            },
            attachHandle = { chatId, approvalId, handle ->
                val running = activeTurn
                val pending =
                    running
                        ?.takeIf { it.chatId == chatId && !it.cancelled.get() }
                        ?.pendingApprovals
                        ?.get(approvalId)
                if (pending == null) {
                    false
                } else {
                    pending.handle = handle
                    true
                }
            },
            unregisterPending = { chatId, approvalId ->
                val running = activeTurn?.takeIf { it.chatId == chatId }
                running?.pendingApprovals?.remove(approvalId)
                onPendingApprovalsChanged(running?.pendingApprovals?.size ?: 0, null)
            },
            onApprovalSettled = { callbacks.saveCurrentChat(active = true) },
            onApprovalRequested = { request ->
                val count = activeTurn?.pendingApprovals?.size ?: 0
                onPendingApprovalsChanged(count, request.title)
            },
        )

    val isBusy: Boolean
        get() = activeTurn?.let { !it.releasedBusy } == true

    fun startTurn(sizeBeforeTurn: Int) {
        val session = currentSession()
        val running = ActiveTurnState(session)
        activeTurn = running
        callbacks.onBusyChanged(true)
        ledger.failure.clearRequestFailure()
        ledger.recordEvent(TranscriptTurnSink.Event.LiveCost(null))

        val configurationName = providerBar.configurationName
        val configuration =
            AgentConfigurations
                .getInstance(project)
                .resolve(configurationName, providerBar.modelName)
        val maxIterations = WorkspaceConfigurationState.getInstance(project).state.maxIterations
        val outputDefaults = AgentConfigurations.getInstance(project).conversationDefaults().defaults
        val agentPrompt = session.activeAgent?.prompt.orEmpty()

        askTool?.bind { question, answers -> presentQuestion(running, question, answers) }
        summarizeTool?.bind(resolveTools(), session.id, configurationName)

        running.future =
            ApplicationManager.getApplication().executeOnPooledThread {
                executeTurnWorker(
                    running,
                    session,
                    configuration,
                    sizeBeforeTurn,
                    maxIterations,
                    outputDefaults,
                    agentPrompt,
                )
            }
    }

    @Suppress("LongParameterList")
    private fun executeTurnWorker(
        running: ActiveTurnState,
        session: ConversationSession,
        configuration: com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration,
        sizeBeforeTurn: Int,
        maxIterations: Int,
        outputDefaults: com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationDefaultsConfig,
        agentPrompt: String,
    ) {
        val endpoint = AICodingAgentEndpoint.from(configuration)
        if (endpoint.token.isBlank()) {
            handleMissingApiKey(running, session, configuration, sizeBeforeTurn)
            return
        }
        try {
            agent.run(
                endpoint = endpoint,
                model = configuration.model,
                maxIterations = maxIterations,
                contextWindowTokens = configuration.contextWindowTokens,
                history = session.messages,
                listener = createListener(running, configuration.model),
                isCancelled = running.cancelled::get,
                reasoning = ReasoningOptions.from(configuration),
                conversationId = session.id,
                maxToolOutputTokens = outputDefaults.maxToolOutputTokens,
                checkToolOutputTokens = outputDefaults.checkToolOutputTokens,
                meter = session.contextMeter,
                agentPrompt = agentPrompt,
            )
            ApplicationManager.getApplication().invokeLater({ endTurn(running) }, project.disposed)
        } catch (e: Throwable) {
            log.warn("The turn failed", e)
            val message = if (running.cancelled.get()) null else e.message ?: "The request failed."
            ApplicationManager.getApplication().invokeLater({
                if (message != null && isStillCurrentChat(running)) {
                    reportTurnFailure(session, sizeBeforeTurn, message)
                }
                endTurn(running)
            }, project.disposed)
        }
    }

    private fun handleMissingApiKey(
        running: ActiveTurnState,
        session: ConversationSession,
        configuration: com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration,
        sizeBeforeTurn: Int,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (!isStillCurrentChat(running)) return@invokeLater
            val dropped = session.rollbackMessagesTo(sizeBeforeTurn)
            if (activeTurn === running) {
                activeTurn = null
                callbacks.onBusyChanged(false)
            }
            offerRetry(sizeBeforeTurn, dropped)
            ChatDialogs.promptForMissingApiKey(project, configuration)
        }, project.disposed)
    }

    fun cancelTurn() {
        val running = activeTurn ?: return
        if (running.releasedBusy) return
        if (!running.cancelled.compareAndSet(false, true)) return

        running.releasedBusy = true
        running.cancelQuestion()
        running.cancelApprovals()
        onPendingApprovalsChanged(0, null)
        running.future?.cancel(true)
        if (isStillCurrentChat(running)) {
            ledger.recordEvent(TranscriptTurnSink.Event.Error("Stopped. The reply is incomplete."))
        }
        callbacks.onBusyChanged(false)
    }

    fun resetTransientState(cancelActive: Boolean = false) {
        if (cancelActive) {
            val running = activeTurn
            activeTurn = null
            if (running != null) {
                running.cancelled.set(true)
                running.releasedBusy = true
                running.cancelQuestion()
                running.cancelApprovals()
                running.future?.cancel(true)
            }
        }
        onPendingApprovalsChanged(0, null)
        ledger.recordEvent(TranscriptTurnSink.Event.LiveCost(null))
    }

    private fun isStillCurrentChat(running: ActiveTurnState): Boolean = currentSession().id == running.chatId

    private fun endTurn(running: ActiveTurnState) {
        val isLatestTurn = activeTurn === running
        if (isLatestTurn) {
            activeTurn = null
        }
        if (!isStillCurrentChat(running)) {
            if (isLatestTurn) callbacks.onBusyChanged(false)
            return
        }
        val costSnapshot = if (isLatestTurn) running.costTracker.take() else null
        ledger.finishTurn(costSnapshot)
        if (isLatestTurn) {
            callbacks.onBusyChanged(false)
        }
        callbacks.saveCurrentChat(active = true)
        TempoTraceExporter.endSubAgentIfActive(running.chatId)
    }

    private fun reportTurnFailure(
        session: ConversationSession,
        sizeBeforeTurn: Int,
        message: String,
    ) {
        runCatching {
            val dropped =
                if (session.messages.size <= sizeBeforeTurn + 1) {
                    session.rollbackMessagesTo(sizeBeforeTurn)
                } else {
                    emptyList()
                }
            val display =
                if (dropped.isEmpty()) {
                    "Sending the last round of tool results failed: $message"
                } else {
                    message
                }
            ledger.recordEvent(TranscriptTurnSink.Event.Error(display))
            offerRetry(sizeBeforeTurn, dropped)
        }.onFailure { log.warn("Could not report the failure in the transcript", it) }
    }

    private fun offerRetry(
        sizeBeforeTurn: Int,
        dropped: List<ChatMessage>,
    ) {
        ledger.failure.markRequestFailed { retryTurn(sizeBeforeTurn, dropped) }
    }

    private fun retryTurn(
        sizeBeforeTurn: Int,
        dropped: List<ChatMessage>,
    ) {
        if (isBusy) return
        val messages = currentSession().messages
        if (dropped.isNotEmpty() && messages.size == sizeBeforeTurn) {
            messages.addAll(dropped)
            startTurn(sizeBeforeTurn)
        } else {
            startTurn(messages.size)
        }
    }

    private fun presentQuestion(
        running: ActiveTurnState,
        question: String,
        answers: List<String>,
    ): String? {
        val result = CompletableFuture<String?>()
        ApplicationManager.getApplication().invokeLater({
            if (result.isDone || running.cancelled.get() || !isStillCurrentChat(running)) return@invokeLater
            running.questionFuture = result
            running.questionHandle =
                ledger.presentQuestion(question, answers) { answer ->
                    if (result.complete(answer)) {
                        running.questionFuture = null
                        running.questionHandle = null
                        callbacks.saveCurrentChat(active = true)
                    }
                }
            callbacks.saveCurrentChat(active = true)
        }, project.disposed)
        return try {
            result.get()
        } catch (_: InterruptedException) {
            result.complete(null)
            ApplicationManager.getApplication().invokeLater({
                if (running.questionFuture === result) running.cancelQuestion()
            }, project.disposed)
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun createListener(
        running: ActiveTurnState,
        model: String,
    ): AICodingAgent.Listener =
        TurnListenerAdapter(
            chatId = running.chatId,
            model = model,
            costTracker = running.costTracker,
            isCancelled = running.cancelled::get,
            ledger = ledger,
            approvalBroker = approvalBroker,
            callbacks = callbacks,
            onEdtIfCurrent = { block -> onEdtIfCurrent(running, block) },
        )

    private fun onEdtIfCurrent(
        running: ActiveTurnState,
        block: () -> Unit,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (isStillCurrentChat(running)) block()
        }, project.disposed)
    }
}
