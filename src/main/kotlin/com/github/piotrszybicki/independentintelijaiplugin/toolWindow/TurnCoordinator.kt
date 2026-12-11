package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgent
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentEndpoint
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentUsage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.HistoryCompaction
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ReasoningOptions
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState
import com.github.piotrszybicki.independentintelijaiplugin.tools.AskTool
import com.github.piotrszybicki.independentintelijaiplugin.tools.SummarizeTool
import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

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

    private class PendingApproval(
        val future: CompletableFuture<ApprovalDecision>,
        @Volatile var handle: TranscriptInteractiveCards.ApprovalHandle? = null,
    )

    private class ActiveTurn(
        val session: ConversationSession,
        val costTracker: TurnCostTracker = TurnCostTracker().apply { begin() },
    ) {
        val chatId: String get() = session.id
        val cancelled = AtomicBoolean(false)

        @Volatile
        var releasedBusy = false

        @Volatile
        var future: Future<*>? = null

        var questionFuture: CompletableFuture<String?>? = null
        var questionHandle: TranscriptInteractiveCards.QuestionHandle? = null
        val pendingApprovals = ConcurrentHashMap<String, PendingApproval>()

        fun cancelQuestion() {
            val pending = questionFuture
            val handle = questionHandle
            questionFuture = null
            questionHandle = null
            if (pending != null && (pending.complete(null) || pending.getNow(null) == null)) {
                handle?.cancel()
            }
        }

        fun cancelApprovals() {
            val entries = pendingApprovals.values.toList()
            pendingApprovals.clear()
            entries.forEach { pending ->
                pending.future.complete(ApprovalDecision.Cancelled)
                pending.handle?.settle("Cancelled")
            }
        }
    }

    private val log = Logger.getInstance(TurnCoordinator::class.java)
    private var activeTurn: ActiveTurn? = null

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
                    running.pendingApprovals[approvalId] = PendingApproval(future)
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

    private val withheldOutputs =
        WithheldOutputController(
            project = project,
            isBusy = { isBusy },
            messages = { currentSession().messages },
            setTurnContinuable = { ledger.recordEvent(TranscriptTurnSink.Event.TurnContinuable(it)) },
            showError = { ledger.recordEvent(TranscriptTurnSink.Event.Error(it)) },
            onContinueTurn = { continueTurn() },
        )

    val isBusy: Boolean
        get() = activeTurn?.let { !it.releasedBusy } == true

    fun startTurn(sizeBeforeTurn: Int) {
        val session = currentSession()
        val running = ActiveTurn(session)
        activeTurn = running
        callbacks.onBusyChanged(true)
        ledger.failure.clearRequestFailure()
        withheldOutputs.settleAll()
        ledger.recordEvent(TranscriptTurnSink.Event.LiveCost(null))

        val configurationName = providerBar.configurationName
        val configuration =
            AgentConfigurations
                .getInstance(project)
                .resolve(configurationName, providerBar.modelName)
        val model = configuration.model
        val maxTokens = maxOf(configuration.maxTokens, session.raisedMaxTokens)
        val maxIterations = WorkspaceConfigurationState.getInstance(project).state.maxIterations
        val outputDefaults = AgentConfigurations.getInstance(project).conversationDefaults().defaults
        val contextWindow = configuration.contextWindowTokens
        val agentPrompt = session.activeAgent?.prompt.orEmpty()

        askTool?.bind { question, answers -> presentQuestion(running, question, answers) }
        summarizeTool?.bind(resolveTools(), session.id, configurationName)

        running.future =
            ApplicationManager.getApplication().executeOnPooledThread {
                val endpoint = AICodingAgentEndpoint.from(configuration)
                if (endpoint.token.isBlank()) {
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
                    return@executeOnPooledThread
                }

                try {
                    val reasoning = ReasoningOptions.from(configuration)
                    agent.run(
                        endpoint = endpoint,
                        model = model,
                        maxTokens = maxTokens,
                        maxIterations = maxIterations,
                        contextWindowTokens = contextWindow,
                        history = session.messages,
                        listener = createListener(running, model),
                        isCancelled = running.cancelled::get,
                        reasoning = reasoning,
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

    fun continueTurn() {
        if (isBusy) return
        startTurn(currentSession().messages.size)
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
        withheldOutputs.clear()
        ledger.recordEvent(TranscriptTurnSink.Event.LiveCost(null))
    }

    private fun isStillCurrentChat(running: ActiveTurn): Boolean = currentSession().id == running.chatId

    private fun endTurn(running: ActiveTurn) {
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
        running: ActiveTurn,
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
        running: ActiveTurn,
        model: String,
    ): AICodingAgent.Listener =
        object : AICodingAgent.Listener {
            override fun onAssistantText(text: String) {
                if (text.isBlank()) return
                onEdtIfCurrent(running) {
                    ledger.recordEvent(TranscriptTurnSink.Event.AssistantText(text))
                }
            }

            override fun onThinking(summary: String) {
                onEdtIfCurrent(running) {
                    ledger.recordEvent(TranscriptTurnSink.Event.Thinking(summary))
                }
            }

            override fun onUsage(usage: AICodingAgentUsage) {
                onEdtIfCurrent(running) {
                    callbacks.onUsageAdded(usage)
                    val total = running.costTracker.add(model, usage) ?: return@onEdtIfCurrent
                    ledger.recordEvent(
                        TranscriptTurnSink.Event.LiveCost(
                            TurnCostTracker.label(total),
                            TurnCostTracker.tooltip(running.costTracker.model, running.costTracker.requests),
                        ),
                    )
                }
            }

            override fun onCompacted(result: HistoryCompaction.Result) {
                onEdtIfCurrent(running) {
                    ledger.recordEvent(TranscriptTurnSink.Event.Compaction(result))
                }
            }

            override fun onContext(
                usedTokens: Int,
                windowTokens: Int,
            ) {
                onEdtIfCurrent(running) {
                    callbacks.onContextUpdated(usedTokens, windowTokens)
                }
            }

            override fun onToolStarted(
                call: AICodingAgent.ToolCallId,
                name: String,
                input: JsonObject,
                interruptible: Boolean,
            ) {
                onEdtIfCurrent(running) {
                    ledger.status.setCancellable(interruptible)
                    ledger.startToolCall(
                        call.requestId,
                        name,
                        ToolSummary.summarize(input),
                        ToolSummary.details(input, ""),
                    )
                }
            }

            override fun onToolCall(
                call: AICodingAgent.ToolCallId,
                name: String,
                input: JsonObject,
                result: String,
                outcome: AICodingAgent.ToolOutcome,
            ) {
                onEdtIfCurrent(running) {
                    ledger.status.setCancellable(true)
                    val status =
                        when (outcome) {
                            AICodingAgent.ToolOutcome.OK -> ChatTranscript.ToolStatus.DONE
                            AICodingAgent.ToolOutcome.FAILED -> ChatTranscript.ToolStatus.FAILED
                            AICodingAgent.ToolOutcome.CANCELLED -> ChatTranscript.ToolStatus.CANCELLED
                            AICodingAgent.ToolOutcome.TOO_LARGE -> ChatTranscript.ToolStatus.FAILED
                        }
                    val card =
                        ledger.completeToolCall(
                            requestId = call.requestId,
                            name = name,
                            summary = ToolSummary.summarize(input),
                            details = ToolSummary.details(input, result),
                            status = status,
                        )
                    if (outcome == AICodingAgent.ToolOutcome.TOO_LARGE && card != null) {
                        withheldOutputs.track(call.toolUseId, card)
                    }
                }
            }

            override fun onMaxTokens(
                limit: Int,
                suggested: Int,
            ): Int? {
                if (running.cancelled.get()) return null
                val decision =
                    approvalBroker.requestApproval(
                        ApprovalRequest.MaxTokensLimit(
                            id = UUID.randomUUID().toString(),
                            conversationId = running.chatId,
                            currentLimit = limit,
                            suggestedLimit = suggested,
                        ),
                    )
                val next =
                    when (decision) {
                        is ApprovalDecision.Approved ->
                            decision.customValue ?: if (suggested > limit) suggested else limit
                        is ApprovalDecision.Denied,
                        ApprovalDecision.Cancelled,
                        -> null
                    }
                onEdtIfCurrent(running) {
                    if (next != null) running.session.raisedMaxTokens = next
                    val message =
                        when {
                            next == null -> "Response hit the max_tokens limit and is incomplete."
                            next != limit -> "Response hit the $limit-token limit — continuing at $next."
                            else -> "Response hit the max_tokens limit — continuing."
                        }
                    ledger.recordEvent(TranscriptTurnSink.Event.Error(message))
                }
                return next
            }

            override fun onMaxIterations(used: Int): Boolean {
                if (running.cancelled.get()) return false
                val decision =
                    approvalBroker.requestApproval(
                        ApprovalRequest.ToolCallLimit(
                            id = UUID.randomUUID().toString(),
                            conversationId = running.chatId,
                            usedRounds = used,
                        ),
                    )
                val extend = decision is ApprovalDecision.Approved
                onEdtIfCurrent(running) {
                    val message =
                        if (extend) {
                            "Tool-call limit reached — continuing."
                        } else {
                            "Stopped after $used rounds of tool calls. The reply is incomplete."
                        }
                    ledger.recordEvent(TranscriptTurnSink.Event.Error(message))
                }
                return extend
            }

            override fun onToolOutputTooLarge(
                name: String,
                toolUseId: String,
                output: String,
                tokens: Int,
                limit: Int,
            ) {
                onEdtIfCurrent(running) {
                    withheldOutputs.offerApproval(name, toolUseId, output, tokens, limit)
                }
            }
        }

    private fun onEdtIfCurrent(
        running: ActiveTurn,
        block: () -> Unit,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (isStillCurrentChat(running)) block()
        }, project.disposed)
    }
}
