package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalScope
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.PolicyDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalStateTest {
    private val shell = ApprovalRequest.ShellCommand("1", "c", "ls", ".", "bash", "")
    private val mcp = ApprovalRequest.McpTool("2", "c", "srv", "tool", "srv__tool", "{}", true, "cmd")
    private val action = ApprovalRequest.IdeAction("3", "c", "id", "Label", null)

    @Test
    fun `shell is approved for the chat only by the category scope`() {
        val state = ChatApprovalState()

        state.record(shell, ApprovalDecision.Approved(ApprovalScope.ONCE))
        assertFalse(state.approveAllShell)

        state.record(shell, ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
        assertTrue(state.approveAllShell)
    }

    @Test
    fun `mcp scopes record a single tool or the whole category`() {
        val state = ChatApprovalState()

        state.record(mcp, ApprovalDecision.Approved(ApprovalScope.ONCE))
        assertTrue(state.approvedMcpTools.isEmpty())
        assertFalse(state.approveAllMcp)

        state.record(mcp, ApprovalDecision.Approved(ApprovalScope.ALWAYS_THIS_TOOL))
        assertEquals(setOf("srv__tool"), state.approvedMcpTools)

        state.record(mcp, ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
        assertTrue(state.approveAllMcp)
    }

    @Test
    fun `other requests are never remembered and forget resets everything`() {
        val state = ChatApprovalState()
        state.record(action, ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
        assertFalse(state.approveAllShell)
        assertFalse(state.approveAllMcp)

        state.record(shell, ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
        state.record(mcp, ApprovalDecision.Approved(ApprovalScope.ALWAYS_THIS_TOOL))
        state.forget()

        assertFalse(state.approveAllShell)
        assertFalse(state.approveAllMcp)
        assertTrue(state.approvedMcpTools.isEmpty())
    }

    @Test
    fun `policy prompts for shell until approved for the chat`() {
        val state = ChatApprovalState()
        val policy = SessionApprovalPolicy(state)

        assertEquals(PolicyDecision.Prompt, policy.evaluate(shell))
        state.approveAllShell = true
        assertEquals(PolicyDecision.Allow, policy.evaluate(shell))
    }

    @Test
    fun `policy allows mcp when confirmation is off, category approved or tool approved`() {
        val state = ChatApprovalState()

        assertEquals(PolicyDecision.Prompt, SessionApprovalPolicy(state).evaluate(mcp))
        assertEquals(PolicyDecision.Allow, SessionApprovalPolicy(state) { false }.evaluate(mcp))

        state.approvedMcpTools.add("srv__tool")
        assertEquals(PolicyDecision.Allow, SessionApprovalPolicy(state).evaluate(mcp))

        val other = ChatApprovalState().apply { approveAllMcp = true }
        assertEquals(PolicyDecision.Allow, SessionApprovalPolicy(other).evaluate(mcp))
    }

    @Test
    fun `policy always prompts for other request types`() {
        assertEquals(PolicyDecision.Prompt, SessionApprovalPolicy(ChatApprovalState()).evaluate(action))
    }
}
