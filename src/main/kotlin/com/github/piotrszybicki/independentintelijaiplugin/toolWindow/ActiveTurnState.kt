package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

internal class ActiveTurnState(
    val session: ConversationSession,
    val costTracker: TurnCostTracker = TurnCostTracker().apply { begin() },
) {
    class PendingApproval(
        val future: CompletableFuture<ApprovalDecision>,
        @Volatile var handle: TranscriptInteractiveCards.ApprovalHandle? = null,
    )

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
