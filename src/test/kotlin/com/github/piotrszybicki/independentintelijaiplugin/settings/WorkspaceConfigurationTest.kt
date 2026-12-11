package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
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
                importedFromLegacyJson = true,
                activeConfiguration = "Anthropic Claude",
                activeModel = "claude-opus-5",
                maxIterations = 25,
                confirmMcpToolCalls = false,
                enabledTools = "ask,read_project_file",
                skillPaths = ".skills\n/extra/skills",
                enabledSkills = "ci-checks",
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
                mcpServerPreferences =
                    mutableListOf(
                        WorkspaceConfigurationState.McpServerPreferenceState(
                            serverName = "github",
                            enabled = false,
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
                            specTemplate = "spec.md",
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
    fun `mcp preferences override workspace enabled flag and tool allowlist while preserving auth`() {
        val server =
            McpServerConfig(
                name = "github",
                url = "https://api.githubcopilot.com/mcp/",
                headers = mapOf("Authorization" to "Bearer \${env:GITHUB_PAT}"),
                enabled = true,
                tools = null,
            )
        val state =
            WorkspaceConfigurationState.State(
                mcpServerPreferences =
                    mutableListOf(
                        WorkspaceConfigurationState.McpServerPreferenceState(
                            serverName = "github",
                            enabled = false,
                            restrictTools = true,
                            tools = mutableListOf("get_me", "get_commit"),
                        ),
                    ),
            )

        val merged = WorkspaceConfigurationMerger.applyMcpPreferences(listOf(server), state).single()
        assertEquals(server.url, merged.url)
        assertEquals(server.headers, merged.headers)
        assertFalse(merged.enabled)
        assertEquals(listOf("get_me", "get_commit"), merged.tools)
    }

    @Test
    fun `legacy JSON and app settings import once without overwriting later workspace edits`() {
        val json =
            """
            {
              "usage-database": { "url": "jdbc:mysql://localhost/db", "enabled": false },
              "find-in-files": { "blocked-phrases": ["do-not-search"] },
              "summarizer": { "configuration": "OpenAI GPT", "model": "gpt-5-mini", "max-tokens": 800 },
              "conversation-defaults": {
                "tools": ["read_project_file"],
                "skills": ["write-tests"],
                "max-tool-output-tokens": 900,
                "check-tool-output-tokens": false
              },
              "agents": [
                { "name": "planner", "description": "Plans work", "prompt": "Plan carefully", "tools": ["read_project_file"] }
              ],
              "mcpServers": {
                "github": { "url": "https://api.githubcopilot.com/mcp/", "tools": ["get_me"] }
              },
              "providers": []
            }
            """.trimIndent()
        val appState =
            AICodingAgentSettingsState.State(
                activeConfiguration = "OpenAI GPT",
                activeModel = "gpt-5",
                maxIterations = 18,
                confirmMcpToolCalls = false,
            )
        val target = WorkspaceConfigurationState.State()

        WorkspaceConfigurationMerger.importLegacy(json, appState, target)

        assertTrue(target.importedFromLegacyJson)
        assertEquals("OpenAI GPT", target.activeConfiguration)
        assertEquals("gpt-5", target.activeModel)
        assertEquals(18, target.maxIterations)
        assertFalse(target.confirmMcpToolCalls)
        assertFalse(target.usageDatabaseEnabled)
        assertEquals(listOf("do-not-search"), target.findInFilesBlockedPhrases)
        assertEquals("planner", target.agents.single().name)
        assertEquals("gpt-5-mini", target.summarizer.model)
        assertEquals(900, target.conversationDefaults.maxToolOutputTokens)
        assertFalse(target.conversationDefaults.checkToolOutputTokens)
        assertEquals(listOf("get_me"), target.mcpServerPreferences.single().tools)

        // Mutate workspace state and verify a second import is a no-op.
        target.maxIterations = 42
        WorkspaceConfigurationMerger.importLegacy(json, appState, target)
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
}
