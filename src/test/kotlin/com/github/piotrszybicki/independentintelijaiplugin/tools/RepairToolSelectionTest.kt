package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentToolPolicy
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationDefaultsConfig
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepairToolSelectionTest {
    @Test
    fun `catalog exposes diagnostic and repair tools separately`() {
        val names = ToolCatalog.entries.map { it.name }
        assertTrue("analyse_and_fix" in names)
        assertTrue("get_file_problems" in names)
        assertFalse("apply_quick_fix" in names)
        assertEquals(setOf("get_file_problems"), ToolCatalog.parse("get_file_problems,apply_quick_fix"))
    }

    @Test
    fun `diagnostic selection never grants the repair tool`() {
        assertEquals(setOf("get_file_problems"), ConversationTools(tools = listOf("get_file_problems")).toolNames)
        assertEquals(
            listOf("get_file_problems"),
            ConversationDefaultsConfig
                .parse(
                    """{"conversation-defaults":{"tools":["get_file_problems"]}}""",
                ).tools,
        )
        assertFalse(AgentToolPolicy.parse("get_file_problems").keeps("analyse_and_fix"))
        assertTrue("get_file_problems" in AgentToolPolicy.parse("+get_file_problems").additions)
        assertFalse(AgentToolPolicy.parse("-get_file_problems").keeps("get_file_problems"))
    }
}
