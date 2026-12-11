package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalPolicy
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.PolicyDecision
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState
import com.intellij.openapi.project.Project

internal class SessionApprovalPolicy(
    private val state: ChatApprovalState,
    private val confirmMcpEnabled: () -> Boolean = { true },
) : ApprovalPolicy {
    constructor(project: Project, state: ChatApprovalState) : this(
        state = state,
        confirmMcpEnabled = { WorkspaceConfigurationState.getInstance(project).state.confirmMcpToolCalls },
    )

    override fun evaluate(request: ApprovalRequest): PolicyDecision =
        when (request) {
            is ApprovalRequest.ShellCommand ->
                if (state.approveAllShell) PolicyDecision.Allow else PolicyDecision.Prompt
            is ApprovalRequest.McpTool -> {
                val confirmEnabled = confirmMcpEnabled()
                if (!confirmEnabled || state.approveAllMcp || request.qualifiedName in state.approvedMcpTools) {
                    PolicyDecision.Allow
                } else {
                    PolicyDecision.Prompt
                }
            }
            else -> PolicyDecision.Prompt
        }
}
