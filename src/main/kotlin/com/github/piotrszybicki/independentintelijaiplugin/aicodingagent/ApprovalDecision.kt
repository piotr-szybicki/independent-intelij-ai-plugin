package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

sealed interface ApprovalDecision {
    data class Approved(
        val scope: ApprovalScope = ApprovalScope.ONCE,
        val customValue: Int? = null,
    ) : ApprovalDecision

    data class Denied(
        val message: String? = null,
    ) : ApprovalDecision

    data object Cancelled : ApprovalDecision
}
