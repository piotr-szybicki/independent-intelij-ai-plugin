package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalPolicy
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.PolicyDecision
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.util.concurrent.CompletableFuture

internal class ChatApprovalBroker(
    private val project: Project,
    private val ledger: TranscriptInteractiveCards,
    private val approvalState: () -> ChatApprovalState,
    private val policy: ApprovalPolicy =
        ApprovalPolicy { request ->
            SessionApprovalPolicy(project, approvalState()).evaluate(request)
        },
    private val isCurrentChat: (String) -> Boolean,
    private val registerPending: (
        conversationId: String,
        approvalId: String,
        future: CompletableFuture<ApprovalDecision>,
    ) -> Boolean,
    private val attachHandle: (
        conversationId: String,
        approvalId: String,
        handle: TranscriptInteractiveCards.ApprovalHandle,
    ) -> Boolean,
    private val unregisterPending: (conversationId: String, approvalId: String) -> Unit,
    private val onApprovalSettled: () -> Unit,
    private val onApprovalRequested: (ApprovalRequest) -> Unit,
) : ApprovalBroker {
    override fun requestApprovalFuture(request: ApprovalRequest): CompletableFuture<ApprovalDecision> {
        when (val evaluation = policy.evaluate(request)) {
            PolicyDecision.Allow -> return CompletableFuture.completedFuture(ApprovalDecision.Approved())
            is PolicyDecision.Deny ->
                return CompletableFuture.completedFuture(ApprovalDecision.Denied(evaluation.reason))
            PolicyDecision.Prompt -> Unit
        }

        if (project.isDisposed) {
            return CompletableFuture.completedFuture(ApprovalDecision.Cancelled)
        }

        val future = CompletableFuture<ApprovalDecision>()
        ApplicationManager.getApplication().invokeLater({
            presentOnEdt(request, future)
        }, project.disposed)
        return future
    }

    private fun presentOnEdt(
        request: ApprovalRequest,
        future: CompletableFuture<ApprovalDecision>,
    ) {
        if (future.isDone) return
        if (request.conversationId.isNotBlank() && !isCurrentChat(request.conversationId)) {
            future.complete(ApprovalDecision.Denied("That chat is no longer active."))
            return
        }
        if (!registerPending(request.conversationId, request.id, future)) {
            future.complete(ApprovalDecision.Cancelled)
            return
        }
        val handle =
            ledger.presentApproval(request) { decision ->
                if (decision is ApprovalDecision.Approved) {
                    approvalState().record(request, decision)
                }
                if (future.complete(decision)) {
                    unregisterPending(request.conversationId, request.id)
                    onApprovalSettled()
                }
            }
        if (!attachHandle(request.conversationId, request.id, handle) || future.isDone) {
            handle.settle(ApprovalRow.formatDecision(future.getNow(ApprovalDecision.Cancelled)))
            return
        }
        onApprovalRequested(request)
        onApprovalSettled()
    }
}
