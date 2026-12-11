package com.github.piotrszybicki.independentintelijaiplugin.mcp

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.intellij.openapi.project.Project
import java.util.UUID

class McpApprovalGate(
    private val confirmEnabled: () -> Boolean,
) {
    constructor(project: Project) : this({ WorkspaceConfigurationState.getInstance(project).state.confirmMcpToolCalls })

    private val gson = GsonBuilder().setPrettyPrinting().create()

    @Volatile
    private var broker: ApprovalBroker? = null

    fun bindBroker(approvalBroker: ApprovalBroker?) {
        broker = approvalBroker
    }

    fun confirm(
        toolName: String,
        server: McpServerConfig,
        input: JsonObject,
        context: ToolExecutionContext = ToolExecutionContext("", "", ""),
    ): ApprovalDecision {
        if (!confirmEnabled()) {
            return ApprovalDecision.Approved()
        }
        val activeBroker = broker ?: return ApprovalDecision.Denied("No approval broker is available.")
        val arguments = gson.toJson(input).let { if (it.length > 2_000) it.take(2_000) + "\n[...]" else it }
        val id = context.toolUseId.ifBlank { UUID.randomUUID().toString() }
        return activeBroker.requestApproval(
            ApprovalRequest.McpTool(
                id = id,
                conversationId = context.conversationId,
                serverName = server.name,
                mcpToolName = toolName,
                qualifiedName = toolName,
                formattedArguments = arguments,
                isStdio = server.isStdio,
                targetOrUrl = if (server.isStdio) server.target else server.url.orEmpty(),
            ),
        )
    }
}
