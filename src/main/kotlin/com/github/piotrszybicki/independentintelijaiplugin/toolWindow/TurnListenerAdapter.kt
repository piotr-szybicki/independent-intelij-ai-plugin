package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgent
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentUsage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.HistoryCompaction
import com.google.gson.JsonObject
import java.util.UUID

internal class TurnListenerAdapter(
    private val chatId: String,
    private val model: String,
    private val costTracker: TurnCostTracker,
    private val isCancelled: () -> Boolean,
    private val ledger: TranscriptLedger,
    private val approvalBroker: ApprovalBroker,
    private val callbacks: TurnCoordinator.Callbacks,
    private val onEdtIfCurrent: (() -> Unit) -> Unit,
) : AICodingAgent.Listener {
    override fun onAssistantText(text: String) {
        if (text.isBlank()) return
        onEdtIfCurrent {
            ledger.recordEvent(TranscriptTurnSink.Event.AssistantText(text))
        }
    }

    override fun onThinking(summary: String) {
        onEdtIfCurrent {
            ledger.recordEvent(TranscriptTurnSink.Event.Thinking(summary))
        }
    }

    override fun onUsage(usage: AICodingAgentUsage) {
        onEdtIfCurrent {
            callbacks.onUsageAdded(usage)
            val total = costTracker.add(model, usage) ?: return@onEdtIfCurrent
            ledger.recordEvent(
                TranscriptTurnSink.Event.LiveCost(
                    TurnCostTracker.label(total),
                    TurnCostTracker.tooltip(costTracker.model, costTracker.requests),
                ),
            )
        }
    }

    override fun onCompacted(result: HistoryCompaction.Result) {
        onEdtIfCurrent {
            ledger.recordEvent(TranscriptTurnSink.Event.Compaction(result))
        }
    }

    override fun onContext(
        usedTokens: Int,
        windowTokens: Int,
    ) {
        onEdtIfCurrent {
            callbacks.onContextUpdated(usedTokens, windowTokens)
        }
    }

    override fun onToolStarted(
        call: AICodingAgent.ToolCallId,
        name: String,
        input: JsonObject,
        interruptible: Boolean,
    ) {
        onEdtIfCurrent {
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
        overTokenLimit: Boolean,
    ) {
        onEdtIfCurrent {
            ledger.status.setCancellable(true)
            val status =
                when (outcome) {
                    AICodingAgent.ToolOutcome.OK -> ChatTranscript.ToolStatus.DONE
                    AICodingAgent.ToolOutcome.FAILED -> ChatTranscript.ToolStatus.FAILED
                    AICodingAgent.ToolOutcome.CANCELLED -> ChatTranscript.ToolStatus.CANCELLED
                }
            ledger.completeToolCall(
                requestId = call.requestId,
                name = name,
                summary = ToolSummary.summarize(input),
                details = ToolSummary.details(input, result),
                status = status,
                overTokenLimit = overTokenLimit,
            )
        }
    }

    override fun onMaxIterations(used: Int): Boolean {
        if (isCancelled()) return false
        val decision =
            approvalBroker.requestApproval(
                ApprovalRequest.ToolCallLimit(
                    id = UUID.randomUUID().toString(),
                    conversationId = chatId,
                    usedRounds = used,
                ),
            )
        val extend = decision is ApprovalDecision.Approved
        onEdtIfCurrent {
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
}
