package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

sealed interface PolicyDecision {
    data object Allow : PolicyDecision

    data class Deny(
        val reason: String,
    ) : PolicyDecision

    data object Prompt : PolicyDecision
}
