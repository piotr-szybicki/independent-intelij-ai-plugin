package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentCatalog
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentFiles
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentPath
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillPath
import com.intellij.openapi.project.Project
import java.nio.file.Path

internal class ChatTurnSubmitter(
    private val project: Project,
    private val currentSession: () -> ConversationSession,
    private val turnCoordinator: TurnCoordinator,
    private val handoffCoordinator: AgentHandoffCoordinator,
    private val composer: ChatComposerPanel,
    private val ledger: TranscriptLedger,
    private val applySessionOption: (SessionOption) -> Unit,
    private val onRefreshContext: () -> Unit,
    private val onClearEmptyChat: (String) -> Unit,
    private val onSaveChat: () -> Unit,
) {
    fun send() {
        if (turnCoordinator.isBusy) return
        val session = currentSession()
        val agents = AgentCatalog.all(project)
        val skills =
            session.pendingInvokedSkills.map {
                OutboundPromptBuilder.SkillBlockInput(it.name, SkillPath.display(project, it.file))
            }
        val returns =
            composer.returnsBar.returns().map { returned ->
                val path = Path.of(returned.path)
                OutboundPromptBuilder.ReturnedSummary(
                    agentName = returned.agentName,
                    displayName = AgentPath.display(project, path),
                    content = AgentFiles.read(path),
                )
            }
        when (
            val decision =
                OutboundPromptBuilder.decide(
                    rawInput = composer.draftText,
                    agents = agents,
                    attachments = composer.attachments.attachments(),
                    skills = skills,
                    returns = returns,
                )
        ) {
            OutboundPromptBuilder.Decision.Empty -> return
            is OutboundPromptBuilder.Decision.BlockedAgentMention -> composer.footer.statusText = decision.reason
            is OutboundPromptBuilder.Decision.StartDraftHandoff ->
                if (handoffCoordinator.beginDraftHandoff(decision.agent)) composer.draftText = ""
            is OutboundPromptBuilder.Decision.StartDirectAgent ->
                handoffCoordinator.startDirectAgent(decision.agent, decision.instructions)
            is OutboundPromptBuilder.Decision.ApplySessionOption -> {
                applySessionOption(decision.option)
                composer.draftText = ""
            }
            is OutboundPromptBuilder.Decision.SendTurn -> submitTurn(session, decision)
        }
    }

    fun restoreCheckpoint(checkpointHistorySize: Int) {
        if (turnCoordinator.isBusy) {
            composer.footer.statusText = "Wait for the current reply to finish before restoring a checkpoint."
            return
        }
        val session = currentSession()
        val checkpoint =
            ledger.rollbackToCheckpoint(checkpointHistorySize) {
                if (checkpointHistorySize > session.messages.size) {
                    recordError(
                        "This checkpoint is no longer available because the older conversation was compacted.",
                    )
                    false
                } else {
                    ChatDialogs.confirmRestoreCheckpoint(project)
                }
            } ?: return

        session.rollbackMessagesTo(checkpointHistorySize)
        session.contextMeter.reset()
        turnCoordinator.resetTransientState()
        onRefreshContext()
        composer.draftText = checkpoint.promptDraft ?: checkpoint.text
        composer.focusInput()
        composer.footer.statusText = "Restored conversation to this prompt. Edit it and send it again."
        if (ledger.isEmpty) {
            session.summarizedTitle = null
            onClearEmptyChat(session.id)
        } else {
            onSaveChat()
        }
    }

    private fun submitTurn(
        session: ConversationSession,
        decision: OutboundPromptBuilder.Decision.SendTurn,
    ) {
        if (decision.unreadableReturns.isNotEmpty()) {
            recordError("Nothing could be read from ${decision.unreadableReturns.joinToString(", ")}.")
        }
        if (decision.apiMessage.isEmpty() && decision.displayMarkdown.isEmpty()) return

        val sizeBeforeTurn = session.messages.size
        session.messages.add(ChatMessage.text("user", decision.apiMessage))
        ledger.recordUserMessage(
            markdown = decision.displayMarkdown,
            checkpointHistorySize = sizeBeforeTurn,
            promptDraft = decision.promptDraft,
        )
        session.promptHistory.record(decision.promptDraft)
        composer.draftText = ""
        composer.clearPendingInputs()
        session.clearInvokedSkills()
        turnCoordinator.startTurn(sizeBeforeTurn)
    }

    private fun recordError(message: String) {
        ledger.recordEvent(TranscriptTurnSink.Event.Error(message))
    }
}
