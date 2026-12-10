package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

sealed interface ApprovalRequest {
    val id: String
    val conversationId: String
    val title: String
    val toolName: String

    data class ShellCommand(
        override val id: String,
        override val conversationId: String,
        val command: String,
        val workingDirectory: String,
        val shellDialect: String,
        val waitDescription: String,
    ) : ApprovalRequest {
        override val title: String = "Run Shell Command"
        override val toolName: String = "run_shell_command"
    }

    data class McpTool(
        override val id: String,
        override val conversationId: String,
        val serverName: String,
        val mcpToolName: String,
        val qualifiedName: String,
        val formattedArguments: String,
        val isStdio: Boolean,
        val targetOrUrl: String,
    ) : ApprovalRequest {
        override val title: String = "Run MCP Tool"
        override val toolName: String = qualifiedName
    }

    data class IdeAction(
        override val id: String,
        override val conversationId: String,
        val actionId: String,
        val label: String,
        val reason: String?,
    ) : ApprovalRequest {
        override val title: String = "Run IDE Action"
        override val toolName: String = "run_action"
    }

    data class LibrarySources(
        override val id: String,
        override val conversationId: String,
        val library: String,
        val actionLabel: String,
        val timeoutSeconds: Int,
    ) : ApprovalRequest {
        override val title: String = "Download Library Sources"
        override val toolName: String = "attach_library_sources"
    }

    data class ToolCallLimit(
        override val id: String,
        override val conversationId: String,
        val usedRounds: Int,
    ) : ApprovalRequest {
        override val title: String = "Tool-Call Limit Reached"
        override val toolName: String = "tool_call_limit"
    }

    data class MaxTokensLimit(
        override val id: String,
        override val conversationId: String,
        val currentLimit: Int,
        val suggestedLimit: Int,
    ) : ApprovalRequest {
        override val title: String = "Response Cut Off"
        override val toolName: String = "max_tokens"
    }
}
