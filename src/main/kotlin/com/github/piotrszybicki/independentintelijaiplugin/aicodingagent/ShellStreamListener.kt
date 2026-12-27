package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

interface ShellStreamListener {
    fun onStarted(
        context: ToolExecutionContext,
        pid: Long,
        onStop: () -> Unit,
    )

    fun onOutput(
        context: ToolExecutionContext,
        text: String,
    )

    fun onFinished(context: ToolExecutionContext)

    fun onClassifierDecision(
        context: ToolExecutionContext,
        decision: String,
        confidence: Double?,
        details: String = "",
    ) = Unit
}
