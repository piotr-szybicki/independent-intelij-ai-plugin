package com.github.piotrszybicki.independentintelijaiplugin.tools

internal data class ShellHangClassification(
    val decision: ShellHangDecision,
    val confidence: Double? = null,
    val requestBody: String? = null,
    val responseBody: String? = null,
)
