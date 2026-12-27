package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.project.Project
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID

class SendShellInputTool(
    private val project: Project,
) : AICodingAgentTool {
    @Volatile
    private var approvalBroker: ApprovalBroker? = null

    override val name = "send_shell_input"
    override val description =
        "Sends input to the stdin of an active shell process started by run_shell_command. " +
            "Requires user approval before writing. Returns output produced after the input is sent."
    override val inputSchema: JsonObject = buildSchema()

    fun bindApprovalBroker(broker: ApprovalBroker?) {
        approvalBroker = broker
    }

    override fun execute(input: JsonObject): String = execute(input, ToolExecutionContext("", "", ""))

    override fun execute(
        input: JsonObject,
        context: ToolExecutionContext,
    ): String {
        val pid = input.get("pid")?.asLong ?: return "Error: missing 'pid'"
        val text = input.get("text")?.asString ?: return "Error: missing 'text'"
        val appendNewline = input.get("append_newline")?.asBoolean ?: true

        val running =
            ActiveShellRegistry.findByPid(pid)
                ?: return "Error: no active shell command found with PID $pid."
        if (running.handler.isProcessTerminated) {
            return "Error: shell command with PID $pid has already terminated."
        }

        val lastLine = ShellIdleDetector.extractLastNonEmptyLine(running.output.lastChunk())
        val isPasswordPrompt = PASSWORD_PROMPT_REGEX.containsMatchIn(lastLine)
        declineMessage(pid, running.command, text, isPasswordPrompt, context)?.let { return it }

        val payload = if (appendNewline) "$text\n" else text
        val outputBefore = running.output.size()
        try {
            val stream = running.handler.processInput
            stream.write(payload.toByteArray(StandardCharsets.UTF_8))
            stream.flush()
        } catch (e: IOException) {
            return "Error: failed to send input to PID $pid: ${e.message}"
        }

        val echoed = if (isPasswordPrompt) "********" else text
        running.handler.notifyTextAvailable("[AI input] $echoed\n", ProcessOutputType.SYSTEM)

        val outcome =
            ShellIdleDetector.await(
                awaitStep = { timeout, unit -> running.finished.await(timeout, unit) },
                sampleCpuNanos = { ShellIdleDetector.treeCpuNanos(running.pid) },
                sampleOutputSize = { running.output.size() },
                sampleOutputTail = { running.output.lastChunk() },
                timeoutSeconds = DEFAULT_WAIT_SECONDS,
                detectIdle = true,
            )

        if (outcome == ShellWaitOutcome.IDLE_PROMPT) {
            ShellConsolePresenter.activateRunToolWindow(project)
        }

        val result =
            ShellConsolePresenter.formatResult(
                project = project,
                command = running.command,
                workDir = running.workDir,
                pid = running.pid,
                consoleTitle = running.consoleTitle,
                output = running.output,
                exitCode = running.handler.exitCode,
                completed = outcome == ShellWaitOutcome.COMPLETED,
                outcome = outcome,
            )
        return if (running.output.size() == outputBefore && outcome != ShellWaitOutcome.COMPLETED) {
            "$result\n\n(no new output since input was sent)"
        } else {
            result
        }
    }

    private fun declineMessage(
        pid: Long,
        command: String,
        text: String,
        isPasswordPrompt: Boolean,
        context: ToolExecutionContext,
    ): String? {
        val broker = approvalBroker ?: return "The user declined to send input: No approval broker is available."
        val id = context.toolUseId.ifBlank { UUID.randomUUID().toString() }
        val decision =
            broker.requestApproval(
                ApprovalRequest.ShellInput(
                    id = id,
                    conversationId = context.conversationId,
                    pid = pid,
                    command = command,
                    text = text,
                    isPasswordPrompt = isPasswordPrompt,
                ),
            )
        return when (decision) {
            is ApprovalDecision.Approved -> null
            is ApprovalDecision.Denied -> {
                val reason =
                    decision.message
                        ?.takeIf { it.isNotBlank() }
                        ?.let { ": $it" }
                        .orEmpty()
                "The user declined to send input to PID $pid$reason."
            }
            ApprovalDecision.Cancelled -> "The user cancelled sending input to PID $pid."
        }
    }

    companion object {
        private const val DEFAULT_WAIT_SECONDS = 120L
        private val PASSWORD_PROMPT_REGEX = Regex("""password|passphrase""", RegexOption.IGNORE_CASE)

        private fun buildSchema(): JsonObject =
            JsonObject().apply {
                addProperty("type", "object")
                add(
                    "properties",
                    JsonObject().apply {
                        add(
                            "pid",
                            JsonObject().apply {
                                addProperty("type", "integer")
                                addProperty("description", "PID of the active shell command (from run_shell_command).")
                            },
                        )
                        add(
                            "text",
                            JsonObject().apply {
                                addProperty("type", "string")
                                addProperty("description", "Text to write to the process stdin.")
                            },
                        )
                        add(
                            "append_newline",
                            JsonObject().apply {
                                addProperty("type", "boolean")
                                addProperty("description", "Optional. Append a newline after text. Defaults to true.")
                            },
                        )
                    },
                )
                add(
                    "required",
                    JsonArray().apply {
                        add("pid")
                        add("text")
                    },
                )
            }
    }
}
