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

    fun toMcpServers(state: WorkspaceConfigurationState.State): List<McpServerConfig> =
        state.mcpServers
            .filter { it.name.isNotBlank() && (it.command.isNotBlank() || it.url.isNotBlank()) }
            .map { entry ->
                McpServerConfig(
                    name = entry.name.trim(),
                    command = entry.command.trim().takeIf { it.isNotBlank() },
                    args = entry.args.filter { it.isNotBlank() },
                    env = entry.env.toMap(),
                    url = entry.url.trim().takeIf { it.isNotBlank() },
                    headers = entry.headers.toMap(),
                    tools = if (entry.restrictTools) cleanList(entry.tools) else null,
                    enabled = entry.enabled,
                    timeoutSeconds = entry.timeoutSeconds.coerceAtLeast(1),
                )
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

    fun importAppDefaults(
        appState: AICodingAgentSettingsState.State?,
        target: WorkspaceConfigurationState.State,
    ) {
        if (target.initializedFromAppDefaults) return
        if (appState != null) {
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
        target.initializedFromAppDefaults = true
    }

    private fun cleanList(items: List<String>): List<String> =
        items
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
}
