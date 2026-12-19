package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentCatalog
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentPath
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredChat
import com.github.piotrszybicki.independentintelijaiplugin.logging.TempoTraceExporter
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

internal class ChatPanelSessionOps(
    private val project: Project,
    private val chatHistory: () -> ChatHistoryService,
    private val toolResolver: ConversationToolResolver,
    private val turnCoordinator: TurnCoordinator,
    private val providerBar: ProviderBar,
    private val ledger: TranscriptLedger,
    private val composer: ChatComposerPanel,
    private val callbacks: Callbacks,
) {
    data class Callbacks(
        val currentSession: () -> ConversationSession,
        val setSession: (ConversationSession) -> Unit,
        val snapshotCurrentSession: () -> StoredChat?,
        val syncSessionChrome: () -> Unit,
        val refreshContextDisplay: (Boolean) -> Unit,
    )

    private val currentSession get() = callbacks.currentSession
    private val setSession get() = callbacks.setSession
    private val snapshotCurrentSession get() = callbacks.snapshotCurrentSession
    private val syncSessionChrome get() = callbacks.syncSessionChrome
    private val refreshContextDisplay get() = callbacks.refreshContextDisplay

    private val restoreStarted = AtomicBoolean(false)

    fun restoreLastChatNow() {
        if (!restoreStarted.compareAndSet(false, true)) return
        ApplicationManager.getApplication().executeOnPooledThread {
            val chat = chatHistory().activeId()?.let { chatHistory().load(it) } ?: return@executeOnPooledThread
            ApplicationManager.getApplication().invokeLater({
                if (currentSession().messages.isEmpty() && ledger.isEmpty) applyStoredChat(chat)
            }, project.disposed)
        }
    }

    fun openChat(id: String) {
        if (id == currentSession().id) return
        if (turnCoordinator.isBusy) {
            composer.footer.statusText = "Wait for the current reply to finish before switching chats."
            return
        }

        val outgoing = snapshotCurrentSession()
        ApplicationManager.getApplication().executeOnPooledThread {
            if (outgoing != null) chatHistory().save(outgoing, active = false)
            val chat = chatHistory().load(id)
            ApplicationManager.getApplication().invokeLater({
                if (chat == null) {
                    ledger.recordEvent(TranscriptTurnSink.Event.Error("That chat could not be opened."))
                } else {
                    applyStoredChat(chat)
                }
            }, project.disposed)
        }
    }

    fun switchToFreshSession(
        id: String = ChatHistoryService.newChatId(),
        createdAt: Long = System.currentTimeMillis(),
        parentChatId: String? = null,
        toolsOverride: ConversationTools? = null,
        providerSelection: Pair<String?, String?>? = null,
    ) {
        val previousId = currentSession().id
        turnCoordinator.resetTransientState(cancelActive = true)
        TempoTraceExporter.registerConversation(
            conversationId = id,
            parentChatId = parentChatId,
            startedAtMillis = createdAt,
        )
        TempoTraceExporter.onSwitchingConversation(previousId, id)
        setSession(
            ConversationSession.fresh(
                defaultTools = toolsOverride ?: toolResolver.defaultConversationTools(),
                id = id,
                createdAt = createdAt,
                parentChatId = parentChatId,
            ),
        )
        if (providerSelection != null) {
            providerBar.setSelection(providerSelection.first, providerSelection.second)
        } else {
            providerBar.seedFromDefault()
        }
        ledger.clear()
        composer.clearPendingInputs()
        syncSessionChrome()
        composer.footer.showContext(0, 0, anchored = false)
    }

    fun startAgentChat(
        childId: String,
        definition: AgentDefinition,
        agentSession: AgentSession,
        spec: String,
        path: Path,
    ) {
        val skills = definition.skills.ifEmpty { toolResolver.defaultConversationTools().skills }
        TempoTraceExporter.registerConversation(
            conversationId = childId,
            parentChatId = agentSession.parentChatId,
            agentName = agentSession.agentName,
        )
        switchToFreshSession(
            id = childId,
            parentChatId = agentSession.parentChatId,
            toolsOverride = ConversationTools(skills = skills),
            providerSelection = definition.configurationName to definition.model,
        )
        val session = currentSession()
        session.agentSession = agentSession
        session.activeAgent = definition
        syncSessionChrome()
        composer.draftText = ""

        val displayPath = AgentPath.display(project, path)
        val checkpointSize = session.messages.size
        session.messages.add(ChatMessage.text("user", spec))
        ledger.recordUserMessage(
            markdown = "**Specification for @${definition.name}** — `$displayPath`\n\n$spec",
            checkpointHistorySize = checkpointSize,
            promptDraft = spec,
        )
        turnCoordinator.startTurn(0)
        composer.footer.statusText = "@${definition.name} is working from $displayPath."
    }

    private fun applyStoredChat(chat: StoredChat) {
        val previousId = currentSession().id
        val parentId = chat.parentChatId ?: chat.agent?.parentChatId
        TempoTraceExporter.registerConversation(
            conversationId = chat.id,
            parentChatId = parentId,
            agentName = chat.agent?.agentName,
            startedAtMillis = chat.createdAt,
        )
        TempoTraceExporter.onSwitchingConversation(previousId, chat.id)
        turnCoordinator.resetTransientState(cancelActive = true)
        setSession(
            ConversationSession.fromStored(
                chat = chat,
                defaultTools = toolResolver.defaultConversationTools(),
                resolveAgent = { agentSession ->
                    AgentCatalog.find(project, agentSession.agentName)
                        ?: AgentCatalog.placeholderFor(agentSession.agentName)
                },
            ),
        )
        composer.clearPendingInputs()
        composer.returnsBar.set(chat.returns.orEmpty())
        providerBar.setSelection(chat.configurationName, chat.model)
        syncSessionChrome()
        refreshContextDisplay(true)
        ledger.load(chat.transcript)
        ApplicationManager.getApplication().executeOnPooledThread { chatHistory().setActiveId(chat.id) }
    }
}
