package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.configurationStore.deserialize
import com.intellij.configurationStore.serialize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceConfigurationTest {
    @Test
    fun `workspace state round-trips through IntelliJ XML serializer`() {
        val original =
            WorkspaceConfigurationState.State(
                initializedFromAppDefaults = true,
                activeConfiguration = "Anthropic Claude",
                activeModel = "claude-opus-5",
                maxIterations = 25,
                confirmMcpToolCalls = false,
                enabledTools = "ask,read_project_file",
                skillPaths = ".skills\n/extra/skills",
                enabledSkills = "ci-checks",
                systemPrompt = "You are a helpful IntelliJ assistant on \${sys:os.name}.",
                providerPreferences =
                    mutableListOf(
                        WorkspaceConfigurationState.ProviderPreferenceState(
                            providerName = "Anthropic Claude",
                            thinking = ThinkingMode.OFF.fileName,
                            effort = Effort.HIGH.fileName,
                            maxTokens = 16000,
                            contextWindowTokens = 128000,
                            requestTimeoutSeconds = 120,
                        ),
                    ),
                mcpServers =
                    mutableListOf(
                        WorkspaceConfigurationState.McpServerState(
                            name = "github",
                            url = "https://api.githubcopilot.com/mcp/",
                            headers = mutableMapOf("Authorization" to "Bearer \${env:GITHUB_PAT}"),
                            enabled = true,
                            restrictTools = true,
                            tools = mutableListOf("get_me", "get_commit"),
                        ),
                    ),
                agents =
                    mutableListOf(
                        WorkspaceConfigurationState.AgentRosterEntryState(
                            name = "reviewer",
                            description = "Reviews PRs",
                            prompt = "Be thorough",
                            tools = mutableListOf("git_diff"),
                            overrideMcpTools = true,
                            mcpTools = mutableListOf("github/*"),
                            skills = mutableListOf("ci-checks"),
                            configurationName = "Anthropic Claude",
                            model = "claude-sonnet-5",
                        ),
                    ),
                conversationDefaults =
                    WorkspaceConfigurationState.ConversationDefaultsState(
                        overrideTools = true,
                        tools = mutableListOf("read_project_file"),
                        overrideMcpTools = true,
                        mcpTools = mutableListOf("github/get_me"),
                        skills = mutableListOf("ci-checks"),
                        maxToolOutputTokens = 750,
                        checkToolOutputTokens = false,
                    ),
                summarizer =
                    WorkspaceConfigurationState.SummarizerState(
                        configurationName = "OpenAI GPT",
                        model = "gpt-5-mini",
                        maxTokens = 900,
                        minInputTokens = 300,
                        thinking = ThinkingMode.OFF.fileName,
                        prompt = "Summarize briefly",
                    ),
                findInFilesBlockedPhrases = mutableListOf("secret", "password"),
                usageDatabaseEnabled = false,
            )

        val xml = serialize(original)
        val restored = deserialize<WorkspaceConfigurationState.State>(xml!!)
        assertEquals(original, restored)
    }

    @Test
    fun `provider preferences override runtime settings while preserving JSON auth`() {
        val base =
            AgentConfiguration.DEFAULT.copy(
                name = "Anthropic Claude",
                url = "https://api.anthropic.com/v1/messages",
                token = "\$AI_API_KEY",
                extraHeaders = mapOf("X-Custom" to "secret-header"),
            )
        val state =
            WorkspaceConfigurationState.State(
                providerPreferences =
                    mutableListOf(
                        WorkspaceConfigurationState.ProviderPreferenceState(
                            providerName = "Anthropic Claude",
                            thinking = ThinkingMode.OFF.fileName,
                            effort = Effort.MAX.fileName,
                            maxTokens = 12_000,
                            contextWindowTokens = 100_000,
                            requestTimeoutSeconds = 90,
                        ),
                    ),
            )

        val merged = WorkspaceConfigurationMerger.applyProviderPreferences(listOf(base), state).single()
        assertEquals(base.url, merged.url)
        assertEquals(base.token, merged.token)
        assertEquals(base.authScheme, merged.authScheme)
        assertEquals(base.extraHeaders, merged.extraHeaders)
        assertEquals(ThinkingMode.OFF, merged.thinking)
        assertEquals(Effort.MAX, merged.effort)
        assertEquals(12_000, merged.maxTokens)
        assertEquals(100_000, merged.contextWindowTokens)
        assertEquals(90, merged.requestTimeoutSeconds)
    }

    @Test
    fun `toMcpServers converts workspace MCP servers directly`() {
        val state =
            WorkspaceConfigurationState.State(
                mcpServers =
                    mutableListOf(
                        WorkspaceConfigurationState.McpServerState(
                            name = "github",
                            url = "https://api.githubcopilot.com/mcp/",
                            headers = mutableMapOf("Authorization" to "Bearer \${env:GITHUB_PAT}"),
                            enabled = false,
                            restrictTools = true,
                            tools = mutableListOf("get_me", "get_commit"),
                        ),
                        WorkspaceConfigurationState.McpServerState(
                            name = "local-fs",
                            command = "npx",
                            args = mutableListOf("-y", "@modelcontextprotocol/server-filesystem", "."),
                            env = mutableMapOf("NODE_ENV" to "production"),
                            enabled = true,
                            restrictTools = false,
                        ),
                    ),
            )

        val servers = WorkspaceConfigurationMerger.toMcpServers(state)
        assertEquals(2, servers.size)
        assertEquals("https://api.githubcopilot.com/mcp/", servers[0].url)
        assertFalse(servers[0].enabled)
        assertEquals(listOf("get_me", "get_commit"), servers[0].tools)
        assertTrue(servers[1].isStdio)
        assertEquals("npx", servers[1].command)
        assertNull(servers[1].tools)
    }

    @Test
    fun `app defaults import once without overwriting later workspace edits`() {
        val appState =
            AICodingAgentSettingsState.State(
                activeConfiguration = "OpenAI GPT",
                activeModel = "gpt-5",
                maxIterations = 18,
                confirmMcpToolCalls = false,
            )
        val target = WorkspaceConfigurationState.State()

        WorkspaceConfigurationMerger.importAppDefaults(appState, target)

        assertTrue(target.initializedFromAppDefaults)
        assertEquals("OpenAI GPT", target.activeConfiguration)
        assertEquals("gpt-5", target.activeModel)
        assertEquals(18, target.maxIterations)
        assertFalse(target.confirmMcpToolCalls)

        target.maxIterations = 42
        WorkspaceConfigurationMerger.importAppDefaults(appState, target)
        assertEquals(42, target.maxIterations)
    }

    @Test
    fun `toSections distinguishes unset conversation default lists from explicit empty lists`() {
        val defaultState = WorkspaceConfigurationState.State()
        val defaultSections = WorkspaceConfigurationMerger.toSections(defaultState)
        assertNull(defaultSections.conversationDefaults.tools)
        assertNull(defaultSections.conversationDefaults.mcpTools)

        val explicitEmpty =
            WorkspaceConfigurationState.State(
                conversationDefaults =
                    WorkspaceConfigurationState.ConversationDefaultsState(
                        overrideTools = true,
                        tools = mutableListOf(),
                        overrideMcpTools = true,
                        mcpTools = mutableListOf(),
                    ),
            )
        val explicitSections = WorkspaceConfigurationMerger.toSections(explicitEmpty)
        assertEquals(emptyList<String>(), explicitSections.conversationDefaults.tools)
        assertEquals(emptyList<String>(), explicitSections.conversationDefaults.mcpTools)
    }

    @Test
    fun `export and import round-trips workspace configuration and handles partial JSON`() {
        val original =
            WorkspaceConfigurationState.State(
                initializedFromAppDefaults = true,
                activeConfiguration = "Anthropic Claude",
                activeModel = "claude-opus-5",
                maxIterations = 15,
                confirmMcpToolCalls = false,
                systemPrompt = "Custom prompt",
                findInFilesBlockedPhrases = mutableListOf("secret"),
                usageDatabaseEnabled = false,
            )

        val json = WorkspaceConfigurationExport.toJson(original)
        val restored = WorkspaceConfigurationExport.fromJson(json)
        assertEquals(original, restored)

        val partial = WorkspaceConfigurationExport.fromJson("""{"systemPrompt": "Only prompt"}""")
        assertEquals("Only prompt", partial.systemPrompt)
        assertEquals(WorkspaceConfigurationState.DEFAULT_MAX_ITERATIONS, partial.maxIterations)
        assertTrue(partial.initializedFromAppDefaults)
    }
}
