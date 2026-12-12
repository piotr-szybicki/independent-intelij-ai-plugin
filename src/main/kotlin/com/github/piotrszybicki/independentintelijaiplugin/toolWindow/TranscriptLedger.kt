package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentHandoff
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentPath
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.intellij.openapi.project.Project
import java.nio.file.Path
import javax.swing.JComponent

internal class TranscriptLedger(
    private val project: Project,
    onCancelTurn: () -> Unit,
    onSideChat: (String) -> Unit,
    private val onRestoreCheckpoint: (Int) -> Unit,
    private val handoffCallbacks: () -> TranscriptInteractiveCards.HandoffCallbacks,
) : TranscriptTurnSink,
    TranscriptInteractiveCards {
    private class Entry(
        var row: StoredRow,
    )

    private val entries = mutableListOf<Entry>()
    private var runningTool: ChatTranscript.RunningTool? = null
    private var runningToolEntry: Entry? = null

    private val transcript =
        ChatTranscript(
            project = project,
            onCancel = onCancelTurn,
            onSideChat = onSideChat,
        ).also { it.component.name = "chat.transcript" }

    val component: JComponent get() = transcript.component

    val failure: TranscriptFailure get() = transcript

    val status: TranscriptStatus get() = transcript

    val isEmpty: Boolean get() = entries.isEmpty()

    val rowsSnapshot: List<StoredRow> get() = entries.map { it.row }

    val lastTurnMarkdown: String get() = transcript.lastTurnMarkdown()

    var onReturnSummary: ((String) -> Boolean)?
        get() = transcript.onReturnSummary
        set(value) {
            transcript.onReturnSummary = value
        }

    fun clear() {
        entries.clear()
        runningTool = null
        runningToolEntry = null
        transcript.clear()
    }

    fun load(storedRows: List<StoredRow>) {
        clear()
        storedRows.forEach { row ->
            val entry = Entry(row)
            entries += entry
            renderEntry(entry)
        }
    }

    fun rollbackToCheckpoint(
        checkpointHistorySize: Int,
        beforeConfirm: () -> Boolean,
    ): StoredRow? {
        val rowIndex =
            entries.indexOfFirst {
                it.row.kind == StoredRow.USER && it.row.checkpointHistorySize == checkpointHistorySize
            }
        val checkpoint = entries.getOrNull(rowIndex)?.row ?: return null
        if (!beforeConfirm()) return null

        entries.subList(rowIndex, entries.size).clear()
        runningTool = null
        runningToolEntry = null
        transcript.clear()
        entries.forEach(::renderEntry)
        return checkpoint
    }

    fun recordUserMessage(
        markdown: String,
        checkpointHistorySize: Int? = null,
        promptDraft: String? = null,
    ) {
        entries +=
            Entry(
                StoredRow(
                    StoredRow.USER,
                    text = markdown,
                    checkpointHistorySize = checkpointHistorySize,
                    promptDraft = promptDraft,
                ),
            )
        checkpointHistorySize?.let { checkpoint ->
            transcript.addRestoreCheckpoint { onRestoreCheckpoint(checkpoint) }
        }
        transcript.addUserMessage(markdown)
    }

    override fun recordEvent(event: TranscriptTurnSink.Event) {
        when (event) {
            is TranscriptTurnSink.Event.AssistantText -> {
                entries += Entry(StoredRow(StoredRow.ASSISTANT, text = event.markdown))
                transcript.addAssistantMessage(event.markdown)
            }
            is TranscriptTurnSink.Event.Thinking -> {
                val headline = ChatTokenFormatter.thinkingHeadline(event.summary)
                entries += Entry(StoredRow(StoredRow.THINKING, summary = headline, details = event.summary))
                transcript.addToolCall("", "thinking", headline, event.summary, ChatTranscript.ToolStatus.DONE)
            }
            is TranscriptTurnSink.Event.Compaction -> {
                val presentation = ChatTokenFormatter.compactionDetails(event.result)
                entries +=
                    Entry(
                        StoredRow(
                            StoredRow.TOOL,
                            name = "compact_context",
                            summary = presentation.summary,
                            details = presentation.details,
                        ),
                    )
                transcript.addToolCall(
                    "",
                    "compact_context",
                    presentation.summary,
                    presentation.details,
                    ChatTranscript.ToolStatus.DONE,
                )
            }
            is TranscriptTurnSink.Event.LiveCost -> transcript.setTurnCost(event.label, event.tooltip)
            is TranscriptTurnSink.Event.Error -> {
                entries += Entry(StoredRow(StoredRow.ERROR, text = event.message))
                transcript.addError(event.message)
            }
        }
    }

    override fun startToolCall(
        requestId: String,
        name: String,
        summary: String,
        details: String,
    ) {
        val entry =
            Entry(
                StoredRow(
                    StoredRow.TOOL,
                    name = name,
                    summary = summary,
                    details = details,
                    requestId = requestId,
                ),
            )
        entries += entry
        runningToolEntry = entry
        runningTool = transcript.startToolCall(requestId, name, summary, details)
    }

    val activeRunningTool: ChatTranscript.RunningTool?
        get() = runningTool

    override fun completeToolCall(
        requestId: String,
        name: String,
        summary: String,
        details: String,
        status: ChatTranscript.ToolStatus,
        overTokenLimit: Boolean,
    ): ChatTranscript.RunningTool? {
        if (runningTool != null) {
            return finishRunningTool(details, status, overTokenLimit)
        }
        entries +=
            Entry(
                StoredRow(
                    StoredRow.TOOL,
                    name = name,
                    summary = summary,
                    details = details,
                    status = stored(status),
                    requestId = requestId,
                    overTokenLimit = overTokenLimit,
                ),
            )
        return transcript.addToolCall(requestId, name, summary, details, status, overTokenLimit)
    }

    override fun finishTurn(costSnapshot: TurnCostTracker.Snapshot?) {
        finishRunningTool(
            details = runningToolEntry?.row?.details.orEmpty(),
            status = ChatTranscript.ToolStatus.FAILED,
        )
        costSnapshot?.let { snapshot ->
            entries +=
                Entry(
                    StoredRow(
                        StoredRow.COST,
                        text = snapshot.cost.toPlainString(),
                        name = snapshot.model,
                        summary = snapshot.requests.toString(),
                    ),
                )
        }
        transcript.endAiTurn()
    }

    override fun presentQuestion(
        question: String,
        answers: List<String>,
        onAnswered: (String) -> Unit,
    ): TranscriptInteractiveCards.QuestionHandle {
        val choices = JsonArray().apply { answers.forEach { add(it) } }.toString()
        val entry = Entry(StoredRow(StoredRow.QUESTION, text = question, details = choices))
        entries += entry
        val questionRow =
            transcript.addQuestion(
                question = question,
                answers = answers,
                onAnswer = { answer ->
                    if (entry in entries) {
                        entry.row = entry.row.copy(summary = answer)
                    }
                    onAnswered(answer)
                },
            )
        return object : TranscriptInteractiveCards.QuestionHandle {
            override fun cancel() {
                questionRow.settle(null)
                if (entry in entries) {
                    entry.row = entry.row.copy(status = StoredRow.CANCELLED)
                }
            }
        }
    }

    override fun presentApproval(
        request: ApprovalRequest,
        onDecision: (ApprovalDecision) -> Unit,
    ): TranscriptInteractiveCards.ApprovalHandle {
        val summaryHtml = ApprovalRow.formatSummaryHtml(request)
        val entry =
            Entry(
                StoredRow(
                    StoredRow.APPROVAL,
                    name = request.title,
                    text = request.toolName,
                    details = summaryHtml,
                ),
            )
        entries += entry
        val approvalRow =
            transcript.addApproval(
                request = request,
                title = request.title,
                summaryHtml = summaryHtml,
                onDecision = { decision ->
                    if (entry in entries) {
                        val statusTag =
                            when (decision) {
                                is ApprovalDecision.Approved -> "approved"
                                is ApprovalDecision.Denied -> "denied"
                                ApprovalDecision.Cancelled -> StoredRow.CANCELLED
                            }
                        entry.row =
                            entry.row.copy(
                                summary = ApprovalRow.formatDecision(decision),
                                status = statusTag,
                            )
                    }
                    onDecision(decision)
                },
            )
        return object : TranscriptInteractiveCards.ApprovalHandle {
            override fun settle(statusText: String) {
                approvalRow.settle(statusText)
                if (entry in entries) {
                    entry.row = entry.row.copy(summary = statusText, status = StoredRow.CANCELLED)
                }
            }
        }
    }

    override fun addHandoff(
        agentName: String,
        description: String,
        displayPath: String,
        handoff: AgentHandoff,
    ) {
        val entry =
            Entry(
                StoredRow(
                    StoredRow.HANDOFF,
                    name = agentName,
                    summary = description,
                    text = displayPath,
                    handoff = handoff,
                ),
            )
        entries += entry
        renderHandoffEntry(entry, handoff, description)
    }

    private fun finishRunningTool(
        details: String,
        status: ChatTranscript.ToolStatus,
        overTokenLimit: Boolean = false,
    ): ChatTranscript.RunningTool? {
        val row = runningTool ?: return null
        val entry = runningToolEntry
        runningTool = null
        runningToolEntry = null

        row.finish(details, status, overTokenLimit)
        if (entry != null && entry in entries) {
            entry.row = entry.row.copy(details = details, status = stored(status), overTokenLimit = overTokenLimit)
        }
        return row
    }

    private fun renderEntry(entry: Entry) {
        val row = entry.row
        when (row.kind) {
            StoredRow.HANDOFF -> row.handoff?.let { renderHandoffEntry(entry, it, row.summary) }
            StoredRow.USER -> {
                row.checkpointHistorySize?.let { checkpoint ->
                    transcript.addRestoreCheckpoint { onRestoreCheckpoint(checkpoint) }
                }
                transcript.addUserMessage(row.text)
            }
            StoredRow.ASSISTANT -> transcript.addAssistantMessage(row.text)
            StoredRow.QUESTION -> {
                val choices =
                    runCatching { JsonParser.parseString(row.details).asJsonArray.map { it.asString } }
                        .getOrDefault(emptyList())
                transcript.addQuestion(row.text, choices, row.summary.takeIf { it.isNotEmpty() })
            }
            StoredRow.APPROVAL -> {
                val settled =
                    if (row.status == null || row.summary.isBlank()) {
                        "Expired (not run)"
                    } else {
                        row.summary
                    }
                transcript.addApproval(
                    request = null,
                    title = row.name.ifBlank { "Approval" },
                    summaryHtml = row.details,
                    savedStatus = settled,
                )
            }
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

    private fun renderHandoffEntry(
        entry: Entry,
        initialHandoff: AgentHandoff,
        description: String,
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
                    if (entry in entries) entry.row = entry.row.copy(handoff = updated)
                }
            },
            onCancel = {
                val current = entry.row.handoff?.takeIf { !it.isSettled } ?: return@addHandoff
                handoffCallbacks().onCancel(current) { updated ->
                    if (entry in entries) entry.row = entry.row.copy(handoff = updated)
                }
            },
            onOpenChat = {
                entry.row.handoff
                    ?.childChatId
                    ?.let { handoffCallbacks().onOpenChildChat(it) }
            },
        )
    }

    private fun stored(status: ChatTranscript.ToolStatus): String? =
        when (status) {
            ChatTranscript.ToolStatus.FAILED -> StoredRow.FAILED
            ChatTranscript.ToolStatus.CANCELLED -> StoredRow.CANCELLED
            else -> null
        }

    private fun toolStatus(saved: String?): ChatTranscript.ToolStatus =
        when (saved) {
            StoredRow.FAILED -> ChatTranscript.ToolStatus.FAILED
            StoredRow.CANCELLED -> ChatTranscript.ToolStatus.CANCELLED
            else -> ChatTranscript.ToolStatus.DONE
        }
}
