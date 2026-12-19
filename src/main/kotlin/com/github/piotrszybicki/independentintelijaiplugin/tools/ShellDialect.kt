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
        val commandArguments =
            when (kind) {
                Kind.POWERSHELL -> listOf("-Command", command)
                Kind.CMD -> listOf("/d", "/s", "/c", command)
                Kind.POSIX -> listOf("-lc", command)
                Kind.WSL -> listOf("--exec", "sh", "-lc", command)
            }
        return GeneralCommandLine(listOf(executable) + configuredArguments + commandArguments)
            .withWorkDirectory(workDir)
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
