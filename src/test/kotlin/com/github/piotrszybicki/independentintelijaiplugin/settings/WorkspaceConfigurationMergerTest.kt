package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState.AgentRosterEntryState
import com.github.piotrszybicki.independentintelijaiplugin.settings.WorkspaceConfigurationState.McpServerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceConfigurationMergerTest {
    @Test
    fun `toMcpServers skips entries without name or target and trims values`() {
        val state =
            WorkspaceConfigurationState.State(
                mcpServers =
                    mutableListOf(
                        McpServerState(name = "  ", command = "cmd"),
                        McpServerState(name = "empty"),
                        McpServerState(
                            name = " ok ",
                            command = " npx ",
                            args = mutableListOf("a", " "),
                            timeoutSeconds = 0,
                        ),
                    ),
            )

        val servers = WorkspaceConfigurationMerger.toMcpServers(state)

        assertEquals(1, servers.size)
        val server = servers.single()
        assertEquals("ok", server.name)
        assertEquals("npx", server.command)
        assertNull(server.url)
        assertEquals(listOf("a"), server.args)
        assertEquals(1, server.timeoutSeconds)
        assertNull(server.tools)
    }

    @Test
    fun `toMcpServers only keeps tool list when restricted and cleans it`() {
        val state =
            WorkspaceConfigurationState.State(
                mcpServers =
                    mutableListOf(
                        McpServerState(
                            name = "s",
                            url = "http://x",
                            restrictTools = true,
                            tools = mutableListOf(" a ", "a", "", "b"),
                        ),
                    ),
            )

        assertEquals(listOf("a", "b"), WorkspaceConfigurationMerger.toMcpServers(state).single().tools)
    }

    @Test
    fun `toSections cleans lists and applies overrides`() {
        val state =
            WorkspaceConfigurationState.State(
                findInFilesBlockedPhrases = mutableListOf(" x ", "x", ""),
                agents =
                    mutableListOf(
                        AgentRosterEntryState(name = " "),
                        AgentRosterEntryState(
                            name = " reviewer ",
                            tools = mutableListOf("a", "a"),
                            overrideMcpTools = true,
                            mcpTools = mutableListOf("m"),
                        ),
                    ),
            )
        state.summarizer.maxTokens = 0
        state.summarizer.minInputTokens = -5
        state.conversationDefaults.overrideTools = true
        state.conversationDefaults.tools = mutableListOf("t", "t")
        state.conversationDefaults.maxToolOutputTokens = -1

        val sections = WorkspaceConfigurationMerger.toSections(state)

        assertEquals(listOf("x"), sections.findInFiles.blockedPhrases)
        val agent = sections.agents.agents.single()
        assertEquals("reviewer", agent.name)
        assertEquals(listOf("a"), agent.tools)
        assertEquals(listOf("m"), agent.mcpTools)
        assertEquals(1, sections.summarizer.maxTokens)
        assertEquals(0, sections.summarizer.minInputTokens)
        assertEquals(listOf("t"), sections.conversationDefaults.tools)
        assertNull(sections.conversationDefaults.mcpTools)
        assertEquals(0, sections.conversationDefaults.maxToolOutputTokens)
    }

    @Test
    fun `importAppDefaults copies app values once`() {
        val app =
            AICodingAgentSettingsState.State(
                activeConfiguration = "cfg",
                activeModel = "model",
                maxIterations = 25,
                confirmMcpToolCalls = false,
                enabledSkills = "skill",
            )
        val target = WorkspaceConfigurationState.State()

        WorkspaceConfigurationMerger.importAppDefaults(app, target)

        assertTrue(target.initializedFromAppDefaults)
        assertEquals("cfg", target.activeConfiguration)
        assertEquals("model", target.activeModel)
        assertEquals(25, target.maxIterations)
        assertFalse(target.confirmMcpToolCalls)
        assertEquals("skill", target.enabledSkills)

        app.activeModel = "other"
        WorkspaceConfigurationMerger.importAppDefaults(app, target)
        assertEquals("model", target.activeModel)
    }

    @Test
    fun `importAppDefaults keeps existing workspace values and tolerates null app state`() {
        val target = WorkspaceConfigurationState.State(activeConfiguration = "mine")

        WorkspaceConfigurationMerger.importAppDefaults(
            AICodingAgentSettingsState.State(activeConfiguration = "app"),
            target,
        )
        assertEquals("mine", target.activeConfiguration)

        val other = WorkspaceConfigurationState.State()
        WorkspaceConfigurationMerger.importAppDefaults(null, other)
        assertTrue(other.initializedFromAppDefaults)
    }
}
