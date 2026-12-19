package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.execution.RunContentExecutor
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.io.File
import java.nio.file.Path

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
    ): String {
        val body =
            runCatching { output.digest(ChatWorkingDirectory.path(project)) }
                .getOrElse { "[Could not read the persistent log: ${it.message}]" }
        return buildString {
            append("$ $command\n")
            append("(in ${workDir.path}, IDE Run console \"$consoleTitle\")\n")
            append("PID (process-tree root): $pid\n")
            append("Full log: ${output.path}\n")
            when {
                duplicate -> {
                    append("Status: still running; the existing process was returned instead of starting it again.\n")
                }
                completed -> {
                    append("Exit code: ${exitCode ?: "unknown"}\n")
                }
                else -> {
                    append("Status: still running after the requested timeout. Do not rerun it.\n")
                }
            }
            if (body.isBlank()) append("\n(no output yet)") else append("\n$body")
        }
    }
}
