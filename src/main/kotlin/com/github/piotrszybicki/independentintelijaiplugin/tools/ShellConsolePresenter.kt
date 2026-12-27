package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.execution.RunContentExecutor
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowId
import com.intellij.openapi.wm.ToolWindowManager
import java.io.File
import java.nio.file.Path
import java.util.Locale

internal object ShellConsolePresenter {
    fun consoleTitle(
        pid: Long,
        command: String,
    ): String {
        val oneLine =
            command
                .lineSequence()
                .firstOrNull()
                .orEmpty()
                .trim()
        val shortened = if (oneLine.length <= 48) oneLine else oneLine.take(45) + "..."
        return "AI [$pid] $shortened"
    }

    fun showConsole(
        project: Project,
        handler: KillableColoredProcessHandler,
        pid: Long,
        command: String,
        workDir: File,
        outputPath: Path,
        consoleTitle: String,
    ) {
        val banner =
            buildString {
                appendLine("AI shell command")
                appendLine("PID (process-tree root): $pid")
                appendLine("Directory: ${workDir.path}")
                appendLine("Log: $outputPath")
                appendLine("Command: $command")
                appendLine()
            }

        ApplicationManager.getApplication().invokeAndWait {
            RunContentExecutor(project, handler)
                .withTitle(consoleTitle)
                .withActivateToolWindow(false)
                .withStop(
                    { handler.destroyProcess() },
                    { !handler.isProcessTerminated && !handler.isProcessTerminating },
                ).run()
            handler.notifyTextAvailable(banner, ProcessOutputType.SYSTEM)
        }
    }

    fun activateRunToolWindow(project: Project) {
        ApplicationManager.getApplication().invokeLater {
            if (!project.isDisposed) {
                ToolWindowManager.getInstance(project).getToolWindow(ToolWindowId.RUN)?.activate(null)
            }
        }
    }

    @Suppress("LongParameterList")
    fun formatResult(
        project: Project,
        command: String,
        workDir: File,
        pid: Long,
        consoleTitle: String,
        output: CommandOutputFile,
        exitCode: Int?,
        completed: Boolean,
        duplicate: Boolean = false,
        outcome: ShellWaitOutcome = if (completed) ShellWaitOutcome.COMPLETED else ShellWaitOutcome.TIMED_OUT,
        idleSeconds: Long = ShellIdleDetector.DEFAULT_IDLE_SECONDS,
        hangDecision: ShellHangClassification? = null,
    ): String {
        val body =
            runCatching { output.digest(ChatWorkingDirectory.path(project)) }
                .getOrElse { "[Could not read the persistent log: ${it.message}]" }
        return buildString {
            append("$ $command\n")
            append("(in ${workDir.path}, IDE Run console \"$consoleTitle\")\n")
            append("PID (process-tree root): $pid\n")
            append("Full log: ${output.path}\n")
            append(formatStatusLine(pid, output, exitCode, duplicate, outcome, idleSeconds, hangDecision))
            if (body.isBlank()) append("\n(no output yet)") else append("\n$body")
        }
    }

    @Suppress("LongParameterList")
    private fun formatStatusLine(
        pid: Long,
        output: CommandOutputFile,
        exitCode: Int?,
        duplicate: Boolean,
        outcome: ShellWaitOutcome,
        idleSeconds: Long,
        hangDecision: ShellHangClassification?,
    ): String {
        val lastLine = ShellIdleDetector.extractLastNonEmptyLine(output.lastChunk())
        val confidenceText =
            hangDecision?.confidence?.let { " (confidence: ${String.format(Locale.ROOT, "%.2f", it)})" }.orEmpty()
        return when {
            duplicate -> {
                "Status: still running; the existing process was returned instead of starting it again.\n"
            }
            outcome == ShellWaitOutcome.COMPLETED -> {
                "Exit code: ${exitCode ?: "unknown"}\n"
            }
            hangDecision?.decision == ShellHangDecision.KILL -> {
                "Status: stopped automatically after being idle for ${idleSeconds}s. " +
                    "Classifier decision: KILL$confidenceText. " +
                    "Last line: \"$lastLine\". Exit code: ${exitCode ?: "unknown"}.\n"
            }
            hangDecision != null -> {
                "Status: still running, idle for ${idleSeconds}s. " +
                    "Classifier decision: ${hangDecision.decision}$confidenceText. " +
                    "Last line: \"$lastLine\". " +
                    "Action required: act on PID $pid accordingly (send_shell_input, " +
                    "re-run non-interactively, wait, or ask the user whether to stop it).\n"
            }
            outcome == ShellWaitOutcome.IDLE_PROMPT -> {
                "Status: still running, appears to be WAITING FOR INPUT. " +
                    "Last line: \"$lastLine\". " +
                    "Action required: decide how to handle PID $pid now — " +
                    "provide input with send_shell_input if you know the answer, " +
                    "re-run non-interactively (e.g. -y, --no-input, -m), " +
                    "wait if it is still expected to progress, " +
                    "or ask the user what to do (including whether to stop it).\n"
            }
            outcome == ShellWaitOutcome.IDLE_GENERIC -> {
                "Status: still running but idle for ${idleSeconds}s (no CPU, no output). " +
                    "It may be waiting for input, the network, or a lock. " +
                    "Action required: decide how to handle PID $pid — wait if it is expected to take " +
                    "time, provide input with send_shell_input if appropriate, or ask the user whether " +
                    "to wait or stop it.\n"
            }
            else -> {
                "Status: still running after the requested timeout. Do not rerun it.\n"
            }
        }
    }
}
