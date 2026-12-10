package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

fun interface ApprovalPolicy {
    fun evaluate(request: ApprovalRequest): PolicyDecision
}
