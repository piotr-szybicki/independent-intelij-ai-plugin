package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.HistoryCompaction

internal interface TranscriptTurnSink {
    sealed interface Event {
        data class AssistantText(
            val markdown: String,
        ) : Event

        data class Thinking(
            val summary: String,
        ) : Event

        data class Compaction(
            val result: HistoryCompaction.Result,
        ) : Event

        data class LiveCost(
            val label: String?,
            val tooltip: String? = null,
        ) : Event

        data class TurnContinuable(
            val offered: Boolean,
        ) : Event

        data class Error(
            val message: String,
        ) : Event
    }

    fun recordEvent(event: Event)

    fun startToolCall(
        requestId: String,
        name: String,
        summary: String,
        details: String,
    )

    fun completeToolCall(
        requestId: String,
        name: String,
        summary: String,
        details: String,
        status: ChatTranscript.ToolStatus,
    ): ChatTranscript.RunningTool?

    fun finishTurn(costSnapshot: TurnCostTracker.Snapshot?)
}
