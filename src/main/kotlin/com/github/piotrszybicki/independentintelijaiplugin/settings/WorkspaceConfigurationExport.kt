package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser

object WorkspaceConfigurationExport {
    private val gson =
        GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create()

    fun toJson(state: WorkspaceConfigurationState.State): String = gson.toJson(state) + "\n"

    fun fromJson(text: String): WorkspaceConfigurationState.State {
        if (text.isBlank()) throw IllegalArgumentException("Configuration file is empty.")
        val element =
            try {
                JsonParser.parseString(text)
            } catch (e: Exception) {
                throw IllegalArgumentException("File is not valid JSON: ${e.message}", e)
            }
        if (element == null || !element.isJsonObject) {
            throw IllegalArgumentException("Expected a JSON object at the top level.")
        }
        val parsed =
            try {
                gson.fromJson(element, WorkspaceConfigurationState.State::class.java)
            } catch (e: Exception) {
                throw IllegalArgumentException("Could not read workspace configuration: ${e.message}", e)
            } ?: throw IllegalArgumentException("Configuration file is empty.")

        return sanitize(parsed)
    }

    private fun <T> orNull(value: T): T? = value

    private fun sanitize(raw: WorkspaceConfigurationState.State): WorkspaceConfigurationState.State {
        val defaults = WorkspaceConfigurationState.State()
        return WorkspaceConfigurationState.State(
            initializedFromAppDefaults = true,
            activeConfiguration = orNull(raw.activeConfiguration).orEmpty(),
            activeModel = orNull(raw.activeModel).orEmpty(),
            maxIterations = raw.maxIterations.takeIf { it >= 1 } ?: defaults.maxIterations,
            confirmMcpToolCalls = raw.confirmMcpToolCalls,
            enabledTools = orNull(raw.enabledTools) ?: defaults.enabledTools,
            skillPaths = orNull(raw.skillPaths) ?: defaults.skillPaths,
            enabledSkills = orNull(raw.enabledSkills).orEmpty(),
            systemPrompt = orNull(raw.systemPrompt).orEmpty(),
            providerPreferences = sanitizeProviders(orNull(raw.providerPreferences)),
            mcpServers = sanitizeMcpServers(orNull(raw.mcpServers)),
            agents = sanitizeAgents(orNull(raw.agents)),
            conversationDefaults = sanitizeDefaults(orNull(raw.conversationDefaults)),
            summarizer = sanitizeSummarizer(orNull(raw.summarizer)),
            findInFilesBlockedPhrases = orNull(raw.findInFilesBlockedPhrases)?.toMutableList() ?: mutableListOf(),
            usageDatabaseEnabled = raw.usageDatabaseEnabled,
        )
    }

    private fun sanitizeProviders(
        items: List<WorkspaceConfigurationState.ProviderPreferenceState>?,
    ): MutableList<WorkspaceConfigurationState.ProviderPreferenceState> =
        items
            ?.map {
                WorkspaceConfigurationState.ProviderPreferenceState(
                    providerName = orNull(it.providerName).orEmpty(),
                    thinking = orNull(it.thinking).orEmpty(),
                    effort = orNull(it.effort).orEmpty(),
                    maxTokens = it.maxTokens,
                    contextWindowTokens = it.contextWindowTokens,
                    requestTimeoutSeconds = it.requestTimeoutSeconds,
                )
            }?.toMutableList() ?: mutableListOf()

    private fun sanitizeMcpServers(
        items: List<WorkspaceConfigurationState.McpServerState>?,
    ): MutableList<WorkspaceConfigurationState.McpServerState> =
        items
            ?.map {
                WorkspaceConfigurationState.McpServerState(
                    name = orNull(it.name).orEmpty(),
                    command = orNull(it.command).orEmpty(),
                    args = orNull(it.args)?.toMutableList() ?: mutableListOf(),
                    env = orNull(it.env)?.toMutableMap() ?: mutableMapOf(),
                    url = orNull(it.url).orEmpty(),
                    headers = orNull(it.headers)?.toMutableMap() ?: mutableMapOf(),
                    enabled = it.enabled,
                    restrictTools = it.restrictTools,
                    tools = orNull(it.tools)?.toMutableList() ?: mutableListOf(),
                    timeoutSeconds = it.timeoutSeconds.coerceAtLeast(1),
                )
            }?.toMutableList() ?: mutableListOf()

    private fun sanitizeAgents(
        items: List<WorkspaceConfigurationState.AgentRosterEntryState>?,
    ): MutableList<WorkspaceConfigurationState.AgentRosterEntryState> =
        items
            ?.map {
                WorkspaceConfigurationState.AgentRosterEntryState(
                    name = orNull(it.name).orEmpty(),
                    description = orNull(it.description).orEmpty(),
                    prompt = orNull(it.prompt).orEmpty(),
                    tools = orNull(it.tools)?.toMutableList() ?: mutableListOf(),
                    overrideMcpTools = it.overrideMcpTools,
                    mcpTools = orNull(it.mcpTools)?.toMutableList() ?: mutableListOf(),
                    skills = orNull(it.skills)?.toMutableList() ?: mutableListOf(),
                    configurationName = orNull(it.configurationName).orEmpty(),
                    model = orNull(it.model).orEmpty(),
                )
            }?.toMutableList() ?: mutableListOf()

    private fun sanitizeDefaults(
        raw: WorkspaceConfigurationState.ConversationDefaultsState?,
    ): WorkspaceConfigurationState.ConversationDefaultsState =
        raw?.let {
            WorkspaceConfigurationState.ConversationDefaultsState(
                overrideTools = it.overrideTools,
                tools = orNull(it.tools)?.toMutableList() ?: mutableListOf(),
                overrideMcpTools = it.overrideMcpTools,
                mcpTools = orNull(it.mcpTools)?.toMutableList() ?: mutableListOf(),
                skills = orNull(it.skills)?.toMutableList() ?: mutableListOf(),
                maxToolOutputTokens = it.maxToolOutputTokens.coerceAtLeast(0),
                checkToolOutputTokens = it.checkToolOutputTokens,
            )
        } ?: WorkspaceConfigurationState.ConversationDefaultsState()

    private fun sanitizeSummarizer(
        raw: WorkspaceConfigurationState.SummarizerState?,
    ): WorkspaceConfigurationState.SummarizerState =
        raw?.let {
            WorkspaceConfigurationState.SummarizerState(
                configurationName = orNull(it.configurationName).orEmpty(),
                model = orNull(it.model).orEmpty(),
                maxTokens = it.maxTokens.coerceAtLeast(1),
                minInputTokens = it.minInputTokens.coerceAtLeast(0),
                thinking = orNull(it.thinking).orEmpty(),
                prompt = orNull(it.prompt).orEmpty(),
            )
        } ?: WorkspaceConfigurationState.SummarizerState()
}
