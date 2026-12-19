package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentHandoff
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentPath
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.google.gson.JsonParser
import com.intellij.openapi.project.Project
import java.nio.file.Path

internal object TranscriptEntryRenderer {
    fun render(
        project: Project,
        transcript: ChatTranscript,
        entry: TranscriptLedger.Entry,
        isAlive: () -> Boolean,
        onRestoreCheckpoint: (Int) -> Unit,
        handoffCallbacks: () -> TranscriptInteractiveCards.HandoffCallbacks,
    ) {
        val row = entry.row
        when (row.kind) {
            StoredRow.HANDOFF ->
                row.handoff?.let {
                    renderHandoff(project, transcript, entry, it, row.summary, isAlive, handoffCallbacks)
                }
            StoredRow.USER -> {
                row.checkpointHistorySize?.let { checkpoint ->
                    transcript.addRestoreCheckpoint { onRestoreCheckpoint(checkpoint) }
                }
                transcript.addUserMessage(row.text)
            }
            StoredRow.ASSISTANT -> transcript.addAssistantMessage(row.text)
            StoredRow.QUESTION -> renderQuestion(transcript, row)
            StoredRow.APPROVAL -> renderApproval(transcript, row)
            StoredRow.TOOL ->
                transcript.addToolCall(
                    row.requestId.orEmpty(),
                    row.name,
                    row.summary,
                    row.details,
                    toolStatus(row.status),
                    row.overTokenLimit,
                )
            StoredRow.THINKING ->
                transcript.addToolCall("", "thinking", row.summary, row.details, ChatTranscript.ToolStatus.DONE)
            StoredRow.COST ->
                row.text.toBigDecimalOrNull()?.let {
                    transcript.setTurnCost(
                        TurnCostTracker.label(it),
                        TurnCostTracker.tooltip(row.name, row.summary.toIntOrNull() ?: 1),
                    )
                }
            else -> transcript.addError(row.text)
        }
    }

    private fun renderQuestion(
        transcript: ChatTranscript,
        row: StoredRow,
    ) {
        val choices =
            runCatching { JsonParser.parseString(row.details).asJsonArray.map { it.asString } }
                .getOrDefault(emptyList())
        transcript.addQuestion(row.text, choices, row.summary.takeIf { it.isNotEmpty() })
    }

    private fun renderApproval(
        transcript: ChatTranscript,
        row: StoredRow,
    ) {
        val settled =
            if (row.status == null || row.summary.isBlank()) "Expired (not run)" else row.summary
        transcript.addApproval(
            request = null,
            title = row.name.ifBlank { "Approval" },
            summaryHtml = row.details,
            savedStatus = settled,
        )
    }

    fun renderHandoff(
        project: Project,
        transcript: ChatTranscript,
        entry: TranscriptLedger.Entry,
        initialHandoff: AgentHandoff,
        description: String,
        isAlive: () -> Boolean,
        handoffCallbacks: () -> TranscriptInteractiveCards.HandoffCallbacks,
    ) {
        val path = Path.of(initialHandoff.specPath)
        transcript.addHandoff(
            agentName = initialHandoff.agentName,
            description = description,
            specName = AgentPath.display(project, path),
            state = initialHandoff.state,
            onOpenSpec = {
                val current = entry.row.handoff ?: initialHandoff
                handoffCallbacks().onOpenSpec(current)
            },
            onProceed = {
                val current = entry.row.handoff?.takeIf { !it.isSettled } ?: return@addHandoff false
                handoffCallbacks().onProceed(current) { updated ->
                    if (isAlive()) entry.row = entry.row.copy(handoff = updated)
                }
            },
            onCancel = {
                val current = entry.row.handoff?.takeIf { !it.isSettled } ?: return@addHandoff
                handoffCallbacks().onCancel(current) { updated ->
                    if (isAlive()) entry.row = entry.row.copy(handoff = updated)
                }
            },
            onOpenChat = {
                entry.row.handoff
                    ?.childChatId
                    ?.let { handoffCallbacks().onOpenChildChat(it) }
            },
        )
    }

    fun stored(status: ChatTranscript.ToolStatus): String? =
        when (status) {
            ChatTranscript.ToolStatus.FAILED -> StoredRow.FAILED
            ChatTranscript.ToolStatus.CANCELLED -> StoredRow.CANCELLED
            else -> null
        }

    fun toolStatus(saved: String?): ChatTranscript.ToolStatus =
        when (saved) {
            StoredRow.FAILED -> ChatTranscript.ToolStatus.FAILED
            StoredRow.CANCELLED -> ChatTranscript.ToolStatus.CANCELLED
            else -> ChatTranscript.ToolStatus.DONE
        }
}
