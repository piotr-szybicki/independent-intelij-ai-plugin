package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillRoot
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog

object WorkspaceConfigurationMerger {
    data class WorkspaceSections(
        val findInFiles: FindInFilesConfig,
        val agents: AgentRosterConfig,
        val summarizer: SummarizerConfig,
        val conversationDefaults: ConversationDefaultsConfig,
    )

    fun applyProviderPreferences(
        providers: List<AgentConfiguration>,
        state: WorkspaceConfigurationState.State,
    ): List<AgentConfiguration> {
        val byName = state.providerPreferences.associateBy { it.providerName }
        return providers.map { provider ->
            val pref = byName[provider.name] ?: return@map provider
            provider.copy(
                thinking = pref.thinking.takeIf { it.isNotBlank() }?.let(ThinkingMode::parse) ?: provider.thinking,
                effort = pref.effort.takeIf { it.isNotBlank() }?.let(Effort::parse) ?: provider.effort,
                maxTokens = pref.maxTokens.takeIf { it >= 1 } ?: provider.maxTokens,
                contextWindowTokens = pref.contextWindowTokens.takeIf { it >= 0 } ?: provider.contextWindowTokens,
                requestTimeoutSeconds = pref.requestTimeoutSeconds.takeIf { it >= 1 } ?: provider.requestTimeoutSeconds,
            )
        }
    }

    fun applyMcpPreferences(
        servers: List<McpServerConfig>,
        state: WorkspaceConfigurationState.State,
    ): List<McpServerConfig> {
        val byName = state.mcpServerPreferences.associateBy { it.serverName }
        return servers.map { server ->
            val pref = byName[server.name] ?: return@map server
            server.copy(
                enabled = pref.enabled,
                tools = if (pref.restrictTools) pref.tools.filter { it.isNotBlank() }.distinct() else null,
            )
        }
    }

    fun toSections(state: WorkspaceConfigurationState.State): WorkspaceSections {
        val findInFiles = FindInFilesConfig(blockedPhrases = cleanList(state.findInFilesBlockedPhrases))
        val agents =
            AgentRosterConfig(
                agents =
                    state.agents
                        .filter { it.name.isNotBlank() }
                        .map { entry ->
                            AgentRosterEntry(
                                name = entry.name.trim(),
                                description = entry.description.trim(),
                                prompt = entry.prompt.trim(),
                                tools = cleanList(entry.tools),
                                configurationName = entry.configurationName.trim(),
                                model = entry.model.trim(),
                                skills = cleanList(entry.skills),
                                specTemplate = entry.specTemplate.trim(),
                                mcpTools = if (entry.overrideMcpTools) cleanList(entry.mcpTools) else null,
                            )
                        },
            )
        val summarizer =
            SummarizerConfig(
                configurationName = state.summarizer.configurationName.trim(),
                model = state.summarizer.model.trim(),
                maxTokens = state.summarizer.maxTokens.coerceAtLeast(1),
                minInputTokens = state.summarizer.minInputTokens.coerceAtLeast(0),
                thinking = ThinkingMode.parse(state.summarizer.thinking) ?: SummarizerConfig.DEFAULT_THINKING,
                prompt = state.summarizer.prompt.trim(),
            )
        val defaultsState = state.conversationDefaults
        val conversationDefaults =
            ConversationDefaultsConfig(
                tools = if (defaultsState.overrideTools) cleanList(defaultsState.tools) else null,
                mcpTools = if (defaultsState.overrideMcpTools) cleanList(defaultsState.mcpTools) else null,
                skills = cleanList(defaultsState.skills),
                maxToolOutputTokens = defaultsState.maxToolOutputTokens.coerceAtLeast(0),
                checkToolOutputTokens = defaultsState.checkToolOutputTokens,
            )
        return WorkspaceSections(findInFiles, agents, summarizer, conversationDefaults)
    }

    private fun cleanList(items: List<String>): List<String> =
        items
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

    fun importLegacy(
        jsonText: String?,
        appState: AICodingAgentSettingsState.State?,
        target: WorkspaceConfigurationState.State,
    ) {
        if (target.importedFromLegacyJson) return
        importAppDefaults(appState, target)
        if (!jsonText.isNullOrBlank()) {
            importJsonSections(jsonText, target)
        }
        target.importedFromLegacyJson = true
    }

    private fun importAppDefaults(
        appState: AICodingAgentSettingsState.State?,
        target: WorkspaceConfigurationState.State,
    ) {
        if (appState == null) return
        if (target.activeConfiguration.isBlank() && appState.activeConfiguration.isNotBlank()) {
            target.activeConfiguration = appState.activeConfiguration
        }
        if (target.activeModel.isBlank() && appState.activeModel.isNotBlank()) {
            target.activeModel = appState.activeModel
        }
        if (appState.maxIterations != WorkspaceConfigurationState.DEFAULT_MAX_ITERATIONS) {
            target.maxIterations = appState.maxIterations
        }
        target.confirmMcpToolCalls = appState.confirmMcpToolCalls
        if (appState.enabledTools != ToolCatalog.DEFAULT_ENABLED) {
            target.enabledTools = appState.enabledTools
        }
        if (appState.skillPaths != SkillRoot.DEFAULT_PATHS) {
            target.skillPaths = appState.skillPaths
        }
        if (appState.enabledSkills.isNotBlank()) {
            target.enabledSkills = appState.enabledSkills
        }
    }

    private fun importJsonSections(
        jsonText: String,
        target: WorkspaceConfigurationState.State,
    ) {
        runCatching { UsageDatabaseConfig.parse(jsonText) }.getOrNull()?.let { db ->
            target.usageDatabaseEnabled = db.enabled
        }
        runCatching { FindInFilesConfig.parse(jsonText) }.getOrNull()?.let { find ->
            if (find.blockedPhrases.isNotEmpty()) {
                target.findInFilesBlockedPhrases = find.blockedPhrases.toMutableList()
            }
        }
        runCatching { AgentRosterConfig.parse(jsonText) }.getOrNull()?.let { roster ->
            if (roster.agents.isNotEmpty()) {
                target.agents =
                    roster.agents
                        .map { entry ->
                            WorkspaceConfigurationState.AgentRosterEntryState(
                                name = entry.name,
                                description = entry.description,
                                prompt = entry.prompt,
                                tools = entry.tools.toMutableList(),
                                overrideMcpTools = entry.mcpTools != null,
                                mcpTools = entry.mcpTools.orEmpty().toMutableList(),
                                skills = entry.skills.toMutableList(),
                                specTemplate = entry.specTemplate,
                                configurationName = entry.configurationName,
                                model = entry.model,
                            )
                        }.toMutableList()
            }
        }
        runCatching { SummarizerConfig.parse(jsonText) }.getOrNull()?.let { sum ->
            target.summarizer =
                WorkspaceConfigurationState.SummarizerState(
                    configurationName = sum.configurationName,
                    model = sum.model,
                    maxTokens = sum.maxTokens,
                    minInputTokens = sum.minInputTokens,
                    thinking = sum.thinking.fileName,
                    prompt = sum.prompt,
                )
        }
        runCatching { ConversationDefaultsConfig.parse(jsonText) }.getOrNull()?.let { defaults ->
            target.conversationDefaults =
                WorkspaceConfigurationState.ConversationDefaultsState(
                    overrideTools = defaults.tools != null,
                    tools = defaults.tools.orEmpty().toMutableList(),
                    overrideMcpTools = defaults.mcpTools != null,
                    mcpTools = defaults.mcpTools.orEmpty().toMutableList(),
                    skills = defaults.skills.toMutableList(),
                    maxToolOutputTokens = defaults.maxToolOutputTokens,
                    checkToolOutputTokens = defaults.checkToolOutputTokens,
                )
        }
        runCatching { McpServerConfig.parseSettings(jsonText) }.getOrNull()?.let { servers ->
            val importedPrefs =
                servers.map { server ->
                    WorkspaceConfigurationState.McpServerPreferenceState(
                        serverName = server.name,
                        enabled = server.enabled,
                        restrictTools = server.tools != null,
                        tools = server.tools.orEmpty().toMutableList(),
                    )
                }
            if (importedPrefs.isNotEmpty()) {
                target.mcpServerPreferences = importedPrefs.toMutableList()
            }
        }
    }
}
