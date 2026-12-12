package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

sealed interface ApprovalDecision {
    data class Approved(
        val scope: ApprovalScope = ApprovalScope.ONCE,
    ) : ApprovalDecision

    data class Denied(
        val message: String? = null,
    ) : ApprovalDecision

    data object Cancelled : ApprovalDecision
}
