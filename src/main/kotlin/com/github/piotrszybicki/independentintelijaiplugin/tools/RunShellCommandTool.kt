package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ShellStreamListener
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.google.gson.JsonObject
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RunShellCommandTool(
    private val project: Project,
) : AICodingAgentTool {
    companion object {
        private const val MAX_TIMEOUT_SECONDS = 600

        fun shellDialect(project: Project): String = ShellDialect.forProject(project).displayName
    }

    private data class CommandKey(
        val workDir: String,
        val command: String,
    )

    private class ActiveCommand(
        val command: String,
        val workDir: File,
        val pid: Long,
        val consoleTitle: String,
        val output: CommandOutputFile,
        val handler: KillableColoredProcessHandler,
        val finished: CountDownLatch,
    )

    @Volatile
    private var approvalBroker: ApprovalBroker? = null

    @Volatile
    private var streamListener: ShellStreamListener? = null
    private val activeCommands = ConcurrentHashMap<CommandKey, ActiveCommand>()

    override val name = "run_shell_command"
    override val description =
        "Runs one shell process in its own persistent IDE Run console, waits for it to finish, and " +
            "returns its exit code and captured output. The console shows the process-tree root PID " +
            "and keeps the full output after the command ends; the same output is also written to a " +
            "persistent log file. The user can stop the process tree from either the chat or Run " +
            "console. Do not repeat a command merely because it is taking a while. For the unusual " +
            "case where a debugger or background process must outlive this call, set timeout_seconds " +
            "explicitly; an identical command that is still active is reported instead of started twice."
    override val inputSchema: JsonObject = ShellCommandSchema.build(MAX_TIMEOUT_SECONDS)

    fun bindApprovalBroker(broker: ApprovalBroker?) {
        approvalBroker = broker
    }

    fun bindStreamListener(listener: ShellStreamListener?) {
        streamListener = listener
    }

    override fun execute(input: JsonObject): String = execute(input, ToolExecutionContext("", "", ""))

    override fun execute(
        input: JsonObject,
        context: ToolExecutionContext,
    ): String {
        val command =
            input
                .get("command")
                ?.asString
                ?.trim()
                .orEmpty()
        if (command.isEmpty()) return "Error: missing 'command'"

        val workDir =
            resolveWorkingDir(input.get("working_dir")?.asString)
                ?: return workingDirError(input.get("working_dir")?.asString)
        val timeoutSeconds = input.get("timeout_seconds")?.asInt?.coerceIn(1, MAX_TIMEOUT_SECONDS)

        val key = CommandKey(normalizedPath(workDir), command)
        activeCommands[key]?.takeIf { !it.handler.isProcessTerminated }?.let { running ->
            return resultFor(running, completed = false, duplicate = true)
        }

        declineMessage(command, workDir, timeoutSeconds, context)?.let { return it }

        val output =
            try {
                CommandOutputFile.create(project)
            } catch (e: Exception) {
                return "Error: could not create the persistent command log: ${e.message}"
            }

        val handler =
            try {
                KillableColoredProcessHandler(ShellDialect.forProject(project).commandLine(command, workDir)).apply {
                    setShouldDestroyProcessRecursively(true)
                }
            } catch (e: Exception) {
                output.close()
                return "Error: could not start the command: ${e.message}\nLog: ${output.path}"
            }

        val running = createActiveCommand(command, workDir, output, handler)
        attachProcessListener(key, running, context)
        registerOrDuplicate(key, running)?.let { return it }

        return runAndAwait(key, running, context, timeoutSeconds)
    }

    private fun resolveWorkingDir(relativeDir: String?): File? {
        val candidate =
            if (relativeDir.isNullOrBlank()) {
                ChatWorkingDirectory.path(project)?.let(::File)
            } else {
                runCatching { PsiTargets.resolveProjectPath(project, relativeDir) }.getOrNull()
            }
        return candidate?.takeIf { it.isDirectory }
    }

    private fun workingDirError(relativeDir: String?): String {
        if (relativeDir.isNullOrBlank()) return "Error: the project has no directory on disk"
        return try {
            val resolved = PsiTargets.resolveProjectPath(project, relativeDir)
            if (resolved == null) {
                "Error: working_dir is outside the project directory: $relativeDir. " +
                    "Use a directory inside the project; omit working_dir or use '.' for the project root."
            } else {
                "Error: working_dir is not a directory: ${resolved.path}"
            }
        } catch (e: IOException) {
            "Error: invalid working_dir '$relativeDir': ${e.message}. " +
                "Omit working_dir or use '.' for the project root."
        }
    }

    private fun normalizedPath(dir: File): String = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)

    private fun declineMessage(
        command: String,
        workDir: File,
        timeoutSeconds: Int?,
        context: ToolExecutionContext,
    ): String? =
        when (val decision = confirm(command, workDir, timeoutSeconds, context)) {
            is ApprovalDecision.Approved -> null
            is ApprovalDecision.Denied -> {
                val reason =
                    decision.message
                        ?.takeIf { it.isNotBlank() }
                        ?.let { ": $it" }
                        .orEmpty()
                "The user declined to run this command$reason. Do not run it again; ask what to do instead."
            }
            ApprovalDecision.Cancelled -> "The user cancelled this command before it ran."
        }

    private fun createActiveCommand(
        command: String,
        workDir: File,
        output: CommandOutputFile,
        handler: KillableColoredProcessHandler,
    ): ActiveCommand {
        val pid = handler.process.pid()
        return ActiveCommand(command, workDir, pid, consoleTitle(pid, command), output, handler, CountDownLatch(1))
    }

    private fun attachProcessListener(
        key: CommandKey,
        running: ActiveCommand,
        context: ToolExecutionContext,
    ) {
        running.handler.addProcessListener(
            object : ProcessListener {
                override fun onTextAvailable(
                    event: ProcessEvent,
                    outputType: Key<*>,
                ) {
                    if (!ProcessOutputType.isSystem(outputType)) {
                        running.output.append(event.text)
                        streamListener?.onOutput(context, event.text)
                    }
                }

                override fun processTerminated(event: ProcessEvent) {
                    running.output.close()
                    activeCommands.remove(key, running)
                    running.finished.countDown()
                    streamListener?.onFinished(context)
                }
            },
        )
    }

    private fun registerOrDuplicate(
        key: CommandKey,
        running: ActiveCommand,
    ): String? {
        while (true) {
            val alreadyRunning = activeCommands.putIfAbsent(key, running) ?: return null
            if (!alreadyRunning.handler.isProcessTerminated) {
                running.handler.killProcess()
                running.output.close()
                return resultFor(alreadyRunning, completed = false, duplicate = true)
            }
            activeCommands.remove(key, alreadyRunning)
        }
    }

    private fun runAndAwait(
        key: CommandKey,
        running: ActiveCommand,
        context: ToolExecutionContext,
        timeoutSeconds: Int?,
    ): String {
        try {
            showConsole(running)
        } catch (e: Exception) {
            activeCommands.remove(key, running)
            running.handler.killProcess()
            running.output.close()
            streamListener?.onFinished(context)
            return "Error: could not open the command console: ${e.message}\nLog: ${running.output.path}"
        }

        streamListener?.onStarted(context, running.pid) {
            ApplicationManager.getApplication().executeOnPooledThread {
                stop(running.handler, running.finished)
            }
        }

        val completed =
            try {
                if (timeoutSeconds == null) {
                    running.finished.await()
                    true
                } else {
                    running.finished.await(timeoutSeconds.toLong(), TimeUnit.SECONDS)
                }
            } catch (e: InterruptedException) {
                stop(running.handler, running.finished)
                throw e
            }

        return resultFor(running, completed)
    }

    private fun showConsole(command: ActiveCommand) {
        ShellConsolePresenter.showConsole(
            project = project,
            handler = command.handler,
            pid = command.pid,
            command = command.command,
            workDir = command.workDir,
            outputPath = command.output.path,
            consoleTitle = command.consoleTitle,
        )
    }

    private fun resultFor(
        running: ActiveCommand,
        completed: Boolean,
        duplicate: Boolean = false,
    ): String =
        ShellConsolePresenter.formatResult(
            project = project,
            command = running.command,
            workDir = running.workDir,
            pid = running.pid,
            consoleTitle = running.consoleTitle,
            output = running.output,
            exitCode = running.handler.exitCode,
            completed = completed,
            duplicate = duplicate,
        )

    private fun stop(
        handler: KillableColoredProcessHandler,
        finished: CountDownLatch,
    ) {
        if (!handler.isProcessTerminated && !handler.isProcessTerminating) handler.destroyProcess()
        if (!finished.await(5, TimeUnit.SECONDS) && !handler.isProcessTerminated) {
            handler.killProcess()
            finished.await(2, TimeUnit.SECONDS)
        }
    }

    private fun confirm(
        command: String,
        workDir: File,
        timeoutSeconds: Int?,
        context: ToolExecutionContext,
    ): ApprovalDecision {
        val broker = approvalBroker ?: return ApprovalDecision.Denied("No approval broker is available.")
        val waitDescription =
            timeoutSeconds?.let { "Returns after ${it}s if it is still running" }
                ?: "Waits until the command finishes or you stop it"
        val id = context.toolUseId.ifBlank { UUID.randomUUID().toString() }
        return broker.requestApproval(
            ApprovalRequest.ShellCommand(
                id = id,
                conversationId = context.conversationId,
                command = command,
                workingDirectory = workDir.path,
                shellDialect = shellDialect(project),
                waitDescription = waitDescription,
            ),
        )
    }

    private fun consoleTitle(
        pid: Long,
        command: String,
    ): String = ShellConsolePresenter.consoleTitle(pid, command)
}
