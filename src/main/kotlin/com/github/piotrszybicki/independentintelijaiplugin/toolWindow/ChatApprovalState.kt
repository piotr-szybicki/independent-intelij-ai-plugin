package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalScope
import java.util.Collections

internal class ChatApprovalState {
    @Volatile
    var approveAllShell: Boolean = false

    @Volatile
    var approveAllMcp: Boolean = false

    val approvedMcpTools: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun forget() {
        approveAllShell = false
        approveAllMcp = false
        approvedMcpTools.clear()
    }

    fun record(
        request: ApprovalRequest,
        decision: ApprovalDecision.Approved,
    ) {
        when (request) {
            is ApprovalRequest.ShellCommand -> {
                if (decision.scope == ApprovalScope.ALWAYS_CATEGORY_IN_CHAT) {
                    approveAllShell = true
                }
            }
            is ApprovalRequest.McpTool -> {
                when (decision.scope) {
                    ApprovalScope.ALWAYS_THIS_TOOL -> approvedMcpTools.add(request.qualifiedName)
                    ApprovalScope.ALWAYS_CATEGORY_IN_CHAT -> approveAllMcp = true
                    ApprovalScope.ONCE -> Unit
                }
            }
            else -> Unit
        }
    }
}
