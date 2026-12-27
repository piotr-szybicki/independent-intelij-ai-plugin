package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ShellStreamListener
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project

internal class ShellStreamBridge(
    private val project: Project,
    private val currentChatId: () -> String,
    private val activeRunningTool: () -> ChatTranscript.RunningTool?,
    private val onDecision: (String, Double?, String) -> Unit = { _, _, _ -> },
) : ShellStreamListener {
    private var activeHandle: LiveConsoleHandle? = null

    override fun onStarted(
        context: ToolExecutionContext,
        pid: Long,
        onStop: () -> Unit,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (currentChatId() == context.conversationId) {
                activeHandle = activeRunningTool()?.attachLiveConsole(pid, onStop)
            }
        }, project.disposed)
    }

    override fun onOutput(
        context: ToolExecutionContext,
        text: String,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (currentChatId() == context.conversationId) {
                activeHandle?.appendOutput(text)
            }
        }, project.disposed)
    }

    override fun onFinished(context: ToolExecutionContext) {
        ApplicationManager.getApplication().invokeLater({
            if (currentChatId() == context.conversationId) {
                activeHandle?.finish()
                activeHandle = null
            }
        }, project.disposed)
    }

    override fun onClassifierDecision(
        context: ToolExecutionContext,
        decision: String,
        confidence: Double?,
        details: String,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (currentChatId() == context.conversationId) {
                onDecision(decision, confidence, details)
            }
        }, project.disposed)
    }
}
