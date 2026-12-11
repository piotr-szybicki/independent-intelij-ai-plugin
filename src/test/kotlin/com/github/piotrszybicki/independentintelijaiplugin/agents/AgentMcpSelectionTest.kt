package com.github.piotrszybicki.independentintelijaiplugin.agents

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMcpSelectionTest {
    @Test
    fun `agent MCP selectors match only the intended server or tool`() {
        val selectors = listOf("github/*")
        assertTrue(AgentMcpSelection.includes(selectors, "github", "mcp__github__search"))
        assertFalse(AgentMcpSelection.includes(selectors, "other", "mcp__other__search"))
        assertTrue(AgentMcpSelection.includes(listOf("*"), "other", "mcp__other__search"))
        assertTrue(AgentMcpSelection.includes(listOf("mcp__github__search"), "github", "mcp__github__search"))
        assertFalse(AgentMcpSelection.includes(emptyList(), "github", "mcp__github__search"))
    }
}
