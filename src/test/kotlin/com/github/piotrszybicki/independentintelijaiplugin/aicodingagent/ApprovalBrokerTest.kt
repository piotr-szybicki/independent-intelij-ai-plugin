package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.toolWindow.ChatApprovalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CompletableFuture

class ApprovalBrokerTest {
    private val shellRequest =
        ApprovalRequest.ShellCommand(
            id = "call-1",
            conversationId = "chat-1",
            command = "echo hello",
            workingDirectory = "/repo",
            shellDialect = "PowerShell",
            waitDescription = "Waits until finished",
        )

    private val mcpRequest =
        ApprovalRequest.McpTool(
            id = "call-2",
            conversationId = "chat-1",
            serverName = "github",
            mcpToolName = "get_me",
            qualifiedName = "mcp__github__get_me",
            formattedArguments = "{}",
            isStdio = false,
            targetOrUrl = "https://example.com",
        )

    @Test
    fun `requestApproval denies on timeout without auto-approving`() {
        val future = CompletableFuture<ApprovalDecision>()
        val broker =
            object : ApprovalBroker {
                override fun requestApprovalFuture(request: ApprovalRequest): CompletableFuture<ApprovalDecision> =
                    future
            }

        val decision = broker.requestApproval(shellRequest, timeoutSeconds = 1L)
        assertTrue(decision is ApprovalDecision.Denied)
        assertTrue(future.isDone)
    }

    @Test
    fun `requestApproval returns Cancelled when interrupted`() {
        val future = CompletableFuture<ApprovalDecision>()
        val broker =
            object : ApprovalBroker {
                override fun requestApprovalFuture(request: ApprovalRequest): CompletableFuture<ApprovalDecision> =
                    future
            }

        Thread.currentThread().interrupt()
        try {
            val decision = broker.requestApproval(shellRequest)
            assertEquals(ApprovalDecision.Cancelled, decision)
            assertTrue(Thread.interrupted())
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `chat approval state records and forgets per-chat always approvals`() {
        val state = ChatApprovalState()
        assertFalse(state.approveAllShell)
        assertFalse(state.approveAllMcp)

        state.record(shellRequest, ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
        assertTrue(state.approveAllShell)

        state.record(mcpRequest, ApprovalDecision.Approved(ApprovalScope.ALWAYS_THIS_TOOL))
        assertTrue(mcpRequest.qualifiedName in state.approvedMcpTools)

        state.record(mcpRequest, ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
        assertTrue(state.approveAllMcp)

        state.forget()
        assertFalse(state.approveAllShell)
        assertFalse(state.approveAllMcp)
        assertTrue(state.approvedMcpTools.isEmpty())
    }
}
