package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentHandoff
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.intellij.openapi.project.Project
import java.util.Locale
import javax.swing.JComponent

internal class TranscriptLedger(
    private val project: Project,
    onCancelTurn: () -> Unit,
    onSideChat: (String) -> Unit,
    private val onRestoreCheckpoint: (Int) -> Unit,
    private val handoffCallbacks: () -> TranscriptInteractiveCards.HandoffCallbacks,
) : TranscriptTurnSink,
    TranscriptInteractiveCards {
    internal class Entry(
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
                    status = TranscriptEntryRenderer.stored(status),
                    requestId = requestId,
                    overTokenLimit = overTokenLimit,
                ),
            )
        return transcript.addToolCall(requestId, name, summary, details, status, overTokenLimit)
    }

    fun addClassifierDecision(
        decision: String,
        confidence: Double?,
        details: String = "",
    ) {
        val confText = confidence?.let { " (${String.format(Locale.ROOT, "%.2f", it)})" }.orEmpty()
        val name = "decision_model"
        val summary = "Decision-1.1 → $decision$confText"
        val status = ChatTranscript.ToolStatus.DONE
        entries +=
            Entry(
                StoredRow(
                    StoredRow.TOOL,
                    name = name,
                    summary = summary,
                    details = details,
                    status = TranscriptEntryRenderer.stored(status),
                    requestId = "",
                ),
            )
        transcript.addToolCall(
            requestId = "",
            name = name,
            summary = summary,
            details = details,
            status = status,
        )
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
    ): TranscriptInteractiveCards.QuestionHandle =
        TranscriptCardPresenter.presentQuestion(transcript, entries, question, answers, onAnswered)

    override fun presentApproval(
        request: ApprovalRequest,
        onDecision: (ApprovalDecision) -> Unit,
    ): TranscriptInteractiveCards.ApprovalHandle =
        TranscriptCardPresenter.presentApproval(transcript, entries, request, onDecision, runningTool)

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
            entry.row =
                entry.row.copy(
                    details = details,
                    status = TranscriptEntryRenderer.stored(status),
                    overTokenLimit = overTokenLimit,
                )
        }
        return row
    }

    private fun renderEntry(entry: Entry) {
        TranscriptEntryRenderer.render(
            project = project,
            transcript = transcript,
            entry = entry,
            isAlive = { entry in entries },
            onRestoreCheckpoint = onRestoreCheckpoint,
            handoffCallbacks = handoffCallbacks,
        )
    }

    private fun renderHandoffEntry(
        entry: Entry,
        initialHandoff: AgentHandoff,
        description: String,
    ) {
        TranscriptEntryRenderer.renderHandoff(
            project = project,
            transcript = transcript,
            entry = entry,
            initialHandoff = initialHandoff,
            description = description,
            isAlive = { entry in entries },
            handoffCallbacks = handoffCallbacks,
        )
    }
}
