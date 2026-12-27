package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.execution.ParametersListUtil
import org.jetbrains.plugins.terminal.TerminalProjectOptionsProvider
import java.io.File

internal class ShellDialect private constructor(
    private val kind: Kind,
    private val configuredCommand: List<String>,
) {
    val displayName: String get() = kind.displayName

    fun commandLine(
        command: String,
        workDir: File,
    ): GeneralCommandLine {
        val executable = configuredCommand.first()
        val configuredArguments = configuredCommand.drop(1).filterNot(kind::isInteractiveOnly)
        val env = nonInteractiveEnvFor(kind)
        val effectiveCommand =
            if (kind == Kind.WSL && env.isNotEmpty()) {
                val exports = env.entries.joinToString(" ") { (k, v) -> "$k=${shellQuote(v)}" }
                "export $exports; $command"
            } else {
                command
            }
        val commandArguments =
            when (kind) {
                Kind.POWERSHELL -> listOf("-Command", effectiveCommand)
                Kind.CMD -> listOf("/d", "/s", "/c", effectiveCommand)
                Kind.POSIX -> listOf("-lc", effectiveCommand)
                Kind.WSL -> listOf("--exec", "sh", "-lc", effectiveCommand)
            }
        val commandLine =
            GeneralCommandLine(listOf(executable) + configuredArguments + commandArguments)
                .withWorkDirectory(workDir)
        if (kind != Kind.WSL) {
            val existingEnv = commandLine.parentEnvironment
            val toAdd = env.filterKeys { it !in existingEnv && System.getenv(it) == null }
            if (toAdd.isNotEmpty()) {
                commandLine.withEnvironment(toAdd)
            }
        }
        return commandLine
    }

    private enum class Kind(
        val displayName: String,
    ) {
        POSIX("a POSIX shell (bash/zsh)"),
        POWERSHELL("PowerShell"),
        CMD("cmd.exe"),
        WSL("a POSIX shell in WSL"),
        ;

        fun isInteractiveOnly(argument: String): Boolean =
            when (this) {
                POWERSHELL -> argument.equals("-NoExit", ignoreCase = true)
                CMD -> argument.equals("/K", ignoreCase = true)
                POSIX -> argument == "-i"
                WSL -> false
            }
    }

    companion object {
        internal val NON_INTERACTIVE_ENV: Map<String, String> =
            linkedMapOf(
                "CI" to "true",
                "GIT_TERMINAL_PROMPT" to "0",
                "GIT_EDITOR" to "true",
                "EDITOR" to "true",
                "VISUAL" to "true",
                "GIT_PAGER" to "cat",
                "PAGER" to "cat",
                "DEBIAN_FRONTEND" to "noninteractive",
                "PIP_NO_INPUT" to "1",
                "NPM_CONFIG_YES" to "true",
            )

        private val WINDOWS_NON_INTERACTIVE_ENV: Map<String, String> =
            linkedMapOf(
                "CI" to "true",
                "GIT_TERMINAL_PROMPT" to "0",
                "GIT_EDITOR" to "cmd /c exit 0",
                "DEBIAN_FRONTEND" to "noninteractive",
                "PIP_NO_INPUT" to "1",
                "NPM_CONFIG_YES" to "true",
            )

        private fun nonInteractiveEnvFor(kind: Kind): Map<String, String> =
            when (kind) {
                Kind.POWERSHELL, Kind.CMD -> WINDOWS_NON_INTERACTIVE_ENV
                Kind.POSIX, Kind.WSL -> NON_INTERACTIVE_ENV
            }

        private fun shellQuote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

        fun forProject(project: Project): ShellDialect {
            val raw =
                runCatching { TerminalProjectOptionsProvider.getInstance(project).shellPath }
                    .getOrNull()
                    .orEmpty()
            val parsed = ParametersListUtil.parse(raw).ifEmpty { fallbackCommand() }
            val executable = parsed.first().lowercase()
            val kind =
                when {
                    executable.endsWith("wsl.exe") || executable.endsWith("wsl") -> Kind.WSL
                    executable.contains("powershell") || executable.contains("pwsh") -> Kind.POWERSHELL
                    executable.endsWith("cmd.exe") || executable.endsWith("cmd") -> Kind.CMD
                    else -> Kind.POSIX
                }
            return ShellDialect(kind, parsed)
        }

        private fun fallbackCommand(): List<String> {
            if (SystemInfo.isWindows) return listOf("powershell.exe")
            val environmentShell = System.getenv("SHELL")
            return if (environmentShell.isNullOrBlank()) listOf("/bin/sh") else listOf(environmentShell)
        }
    }
}
