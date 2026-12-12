package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

internal interface TranscriptTools {
    fun addToolCall(
        requestId: String,
        name: String,
        summary: String,
        details: String,
        status: ChatTranscript.ToolStatus = ChatTranscript.ToolStatus.DONE,
        overTokenLimit: Boolean = false,
    ): ChatTranscript.RunningTool

    fun startToolCall(
        requestId: String,
        name: String,
        summary: String,
        details: String,
    ): ChatTranscript.RunningTool

    fun endAiTurn()
}
