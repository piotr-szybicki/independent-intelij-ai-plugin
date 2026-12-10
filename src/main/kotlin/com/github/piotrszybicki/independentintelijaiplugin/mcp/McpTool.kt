package com.github.piotrszybicki.independentintelijaiplugin.mcp

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger

class McpTool(
    private val server: McpServerConfig,
    private val client: McpClient,
    private val descriptor: McpToolDescriptor,
    private val approvals: McpApprovalGate,
    override val name: String,
) : AICodingAgentTool {
    companion object {
        private val LOG = Logger.getInstance(McpTool::class.java)

        private val ILLEGAL_IN_NAME = Regex("[^a-zA-Z0-9_-]")
        private const val MAX_NAME_LENGTH = 128

        fun qualifiedName(
            server: String,
            tool: String,
        ): String = "mcp__${sanitize(server)}__${sanitize(tool)}".take(MAX_NAME_LENGTH)

        private fun sanitize(value: String) = ILLEGAL_IN_NAME.replace(value, "_")
    }

    override val interruptible = true

    val serverName: String get() = server.name

    val toolName: String get() = descriptor.name

    val toolDescription: String get() = descriptor.description

    override val description: String =
        buildString {
            append("(via the MCP server \"${server.name}\") ")
            val given = descriptor.description.trim()
            append(given.ifEmpty { "No description was provided by the server." })
        }

    override val inputSchema: JsonObject =
        descriptor.inputSchema.deepCopy().apply {
            if (!has("type")) addProperty("type", "object")
            if (!has("properties")) add("properties", JsonObject())
        }

    override fun execute(input: JsonObject): String = execute(input, ToolExecutionContext("", "", ""))

    override fun execute(
        input: JsonObject,
        context: ToolExecutionContext,
    ): String {
        when (val decision = approvals.confirm(name, server, input, context)) {
            is ApprovalDecision.Approved -> Unit
            is ApprovalDecision.Denied -> {
                val reason =
                    decision.message
                        ?.takeIf { it.isNotBlank() }
                        ?.let { ": $it" }
                        .orEmpty()
                return "The user declined this MCP tool call$reason. Do not call it again; ask what to do instead."
            }
            ApprovalDecision.Cancelled -> {
                return "The user cancelled this MCP tool call before it ran."
            }
        }

        return try {
            client.callTool(descriptor.name, input)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            "The call to \"${descriptor.name}\" was interrupted."
        } catch (e: Exception) {
            LOG.info("MCP tool '$name' failed: ${e.message}")
            "Error: the MCP server \"${server.name}\" could not run \"${descriptor.name}\": ${e.message}"
        }
    }
}
