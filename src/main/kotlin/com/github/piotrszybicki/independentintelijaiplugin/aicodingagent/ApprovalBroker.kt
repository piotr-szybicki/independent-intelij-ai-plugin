package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

interface ApprovalBroker {
    fun requestApprovalFuture(request: ApprovalRequest): CompletableFuture<ApprovalDecision>

    fun requestApproval(
        request: ApprovalRequest,
        timeoutSeconds: Long = 0L,
    ): ApprovalDecision {
        val future = requestApprovalFuture(request)
        return try {
            if (timeoutSeconds > 0L) {
                future.get(timeoutSeconds, TimeUnit.SECONDS)
            } else {
                future.get()
            }
        } catch (_: TimeoutException) {
            future.complete(ApprovalDecision.Denied("Approval timed out."))
            ApprovalDecision.Denied("Approval timed out.")
        } catch (_: InterruptedException) {
            future.complete(ApprovalDecision.Cancelled)
            Thread.currentThread().interrupt()
            ApprovalDecision.Cancelled
        }
    }

    suspend fun awaitApproval(request: ApprovalRequest): ApprovalDecision {
        val future = requestApprovalFuture(request)
        return suspendCoroutine { continuation ->
            future.whenComplete { decision, error ->
                continuation.resume(
                    if (error != null) ApprovalDecision.Cancelled else (decision ?: ApprovalDecision.Cancelled),
                )
            }
        }
    }
}
