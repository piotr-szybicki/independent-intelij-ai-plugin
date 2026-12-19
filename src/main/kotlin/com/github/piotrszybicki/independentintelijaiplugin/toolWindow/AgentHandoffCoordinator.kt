package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentCatalog
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentFiles
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentHandoff
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentPath
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentReturn
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryHierarchy
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.logging.TempoTraceExporter
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.nio.file.Path

internal class AgentHandoffCoordinator(
    private val project: Project,
    private val chatHistory: () -> ChatHistoryService,
    private val ledger: TranscriptLedger,
    private val setStatus: (String) -> Unit,
    private val isBusy: () -> Boolean,
    private val currentSession: () -> ConversationSession,
    private val host: Host,
) : TranscriptInteractiveCards.HandoffCallbacks {
    interface Host {
        fun saveCurrentChat(
            active: Boolean,
            background: Boolean = true,
        )

        fun openChat(id: String)

        fun launchAgentSession(
            childId: String,
            definition: AgentDefinition,
            session: AgentSession,
            spec: String,
            specPath: Path,
        )
    }

    fun beginDraftHandoff(definition: AgentDefinition): Boolean {
        if (isBusy()) {
            setStatus("Wait for the current reply to finish before handing over.")
            return false
        }
        if (currentConversationLevel() >= MAX_CONVERSATION_LEVELS) {
            setStatus(
                "Agent handoffs are limited to $MAX_CONVERSATION_LEVELS conversation levels. " +
                    "Return to a parent chat to start another agent.",
            )
            return false
        }

        val reply = ledger.lastTurnMarkdown
        val path = AgentFiles.spec(project, definition, reply)
        if (path == null) {
            recordError("The specification for @${definition.name} could not be written to .cache.")
            return false
        }

        val handoff = AgentHandoff(definition.name, path.toString(), currentSession().id)
        ledger.addHandoff(
            agentName = definition.name,
            description = definition.description,
            displayPath = AgentPath.display(project, path),
            handoff = handoff,
        )
        AgentFiles.open(project, path)
        host.saveCurrentChat(active = true)
        setStatus(
            if (reply.isBlank()) {
                "There was no closing reply to draft from, so the spec starts from @${definition.name}'s template."
            } else {
                "Edit the spec, then press Proceed to start @${definition.name}."
            },
        )
        return true
    }

    fun startDirectAgent(
        definition: AgentDefinition,
        instructions: String,
    ): Boolean {
        if (currentConversationLevel() >= MAX_CONVERSATION_LEVELS) {
            setStatus("Agent handoffs are limited to $MAX_CONVERSATION_LEVELS conversation levels.")
            return false
        }
        val path = AgentFiles.spec(project, definition, instructions)
        if (path == null) {
            recordError("The specification for @${definition.name} could not be written to .cache.")
            return false
        }
        val parentId = currentSession().id
        val childId = ChatHistoryService.newChatId()
        val handoff =
            AgentHandoff(
                definition.name,
                path.toString(),
                parentId,
                childChatId = childId,
                state = AgentHandoff.PROCEEDED,
            )
        ledger.addHandoff(
            agentName = definition.name,
            description = definition.description,
            displayPath = AgentPath.display(project, path),
            handoff = handoff,
        )
        host.saveCurrentChat(active = false, background = false)
        host.launchAgentSession(
            childId = childId,
            definition = definition,
            session = AgentSession(definition.name, parentId, path.toString()),
            spec = instructions,
            specPath = path,
        )
        return true
    }

    fun prepareToolHandoff(
        definition: AgentDefinition,
        task: String,
    ): String {
        var allowed = false
        ApplicationManager.getApplication().invokeAndWait {
            allowed = currentConversationLevel() < MAX_CONVERSATION_LEVELS
        }
        if (!allowed) {
            return "Error: agent hand-offs are limited to $MAX_CONVERSATION_LEVELS conversation levels."
        }

        val path =
            AgentFiles.spec(project, definition, task)
                ?: return "Error: the specification for @${definition.name} could not be written to .cache."

        var result = ""
        ApplicationManager.getApplication().invokeAndWait {
            val handoff = AgentHandoff(definition.name, path.toString(), currentSession().id)
            ledger.addHandoff(
                agentName = definition.name,
                description = definition.description,
                displayPath = AgentPath.display(project, path),
                handoff = handoff,
            )
            AgentFiles.open(project, path)
            host.saveCurrentChat(active = true)
            result =
                "Prepared a draft hand-off to @${definition.name}. The user must review the " +
                "specification and press Proceed before that agent starts."
        }
        return result
    }

    fun returnSummaryToParent(markdown: String): Boolean {
        val current = currentSession()
        val session = current.agentSession ?: return false
        val parentChatId = session.parentChatId ?: return false

        val path = AgentFiles.summary(project, session.agentName, markdown)
        if (path == null) {
            recordError("The summary could not be written to .cache.")
            return false
        }

        val returned = AgentReturn(session.agentName, current.id, path.toString())
        if (!chatHistory().addReturn(parentChatId, returned)) {
            recordError("The chat that started this agent is no longer in the history, so nothing was returned.")
            return false
        }

        AgentFiles.open(project, path)
        TempoTraceExporter.endConversation(current.id)
        setStatus(
            "Returned to the chat that started this agent — edit ${AgentPath.display(project, path)} " +
                "there before sending it.",
        )
        host.openChat(parentChatId)
        return true
    }

    override fun onOpenSpec(handoff: AgentHandoff) {
        val path = Path.of(handoff.specPath)
        if (!AgentFiles.open(project, path)) {
            recordError("$path could not be opened.")
        }
    }

    override fun onProceed(
        current: AgentHandoff,
        settle: (AgentHandoff) -> Unit,
    ): Boolean {
        if (isBusy()) {
            setStatus("Wait for the current reply to finish before handing over.")
            return false
        }

        val definition = AgentCatalog.find(project, current.agentName)
        if (definition == null) {
            recordError("@${current.agentName} is no longer defined, so nothing was handed over.")
            return false
        }

        val path = Path.of(current.specPath)
        val spec = AgentFiles.read(path)?.takeIf { it.isNotBlank() }
        if (spec == null) {
            recordError(
                "${AgentPath.display(project, path)} is empty or could not be read, " +
                    "so nothing was handed over.",
            )
            return false
        }

        val parentId = currentSession().id
        val childId = ChatHistoryService.newChatId()
        val session = AgentSession(definition.name, parentId, current.specPath)
        settle(current.copy(childChatId = childId, state = AgentHandoff.PROCEEDED))
        host.saveCurrentChat(active = false)
        host.launchAgentSession(childId, definition, session, spec, path)
        return true
    }

    override fun onCancel(
        current: AgentHandoff,
        settle: (AgentHandoff) -> Unit,
    ) {
        settle(current.copy(state = AgentHandoff.CANCELLED))
        host.saveCurrentChat(active = true)
        setStatus("The hand-off to @${current.agentName} was dropped.")
    }

    override fun onOpenChildChat(childChatId: String) {
        host.openChat(childChatId)
    }

    private fun recordError(message: String) {
        ledger.recordEvent(TranscriptTurnSink.Event.Error(message))
    }

    private fun currentConversationLevel(): Int {
        val current = currentSession()
        val chats = chatHistory().chats()
        ChatHistoryHierarchy.levelOf(current.id, chats)?.let { return it }
        val parentChatId = current.effectiveParentChatId ?: return 1
        return ChatHistoryHierarchy.levelOf(parentChatId, chats)?.plus(1) ?: MAX_CONVERSATION_LEVELS
    }

    private companion object {
        private const val MAX_CONVERSATION_LEVELS = 3
    }
}
