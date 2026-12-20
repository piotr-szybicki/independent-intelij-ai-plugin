package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillRoot
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.project.Project

@Service(Service.Level.PROJECT)
@State(name = "AICodingAgentWorkspaceSettings", storages = [Storage("aiCodingAgent.xml")])
class WorkspaceConfigurationState : PersistentStateComponent<WorkspaceConfigurationState.State> {
    data class ProviderPreferenceState(
        var providerName: String = "",
        var thinking: String = "",
        var effort: String = "",
        var contextWindowTokens: Int = UNSET_INT,
        var requestTimeoutSeconds: Int = UNSET_INT,
    )

    data class McpServerState(
        var name: String = "",
        var command: String = "",
        var args: MutableList<String> = mutableListOf(),
        var env: MutableMap<String, String> = mutableMapOf(),
        var url: String = "",
        var headers: MutableMap<String, String> = mutableMapOf(),
        var enabled: Boolean = true,
        var restrictTools: Boolean = false,
        var tools: MutableList<String> = mutableListOf(),
        var timeoutSeconds: Int = McpServerConfig.DEFAULT_TIMEOUT_SECONDS,
    )

    data class AgentRosterEntryState(
        var name: String = "",
        var description: String = "",
        var prompt: String = "",
        var tools: MutableList<String> = mutableListOf(),
        var overrideMcpTools: Boolean = false,
        var mcpTools: MutableList<String> = mutableListOf(),
        var skills: MutableList<String> = mutableListOf(),
        var configurationName: String = "",
        var model: String = "",
    )

    data class ConversationDefaultsState(
        var overrideTools: Boolean = false,
        var tools: MutableList<String> = mutableListOf(),
        var overrideMcpTools: Boolean = false,
        var mcpTools: MutableList<String> = mutableListOf(),
        var skills: MutableList<String> = mutableListOf(),
        var maxToolOutputTokens: Int = DEFAULT_MAX_TOOL_OUTPUT_TOKENS,
        var checkToolOutputTokens: Boolean = true,
    )

    data class SummarizerState(
        var configurationName: String = "",
        var model: String = "",
        var maxTokens: Int = SummarizerConfig.DEFAULT_MAX_TOKENS,
        var minInputTokens: Int = SummarizerConfig.DEFAULT_MIN_INPUT_TOKENS,
        var thinking: String = SummarizerConfig.DEFAULT_THINKING.fileName,
        var prompt: String = "",
    )

    data class State(
        var initializedFromAppDefaults: Boolean = false,
        var activeConfiguration: String = "",
        var activeModel: String = "",
        var maxIterations: Int = DEFAULT_MAX_ITERATIONS,
        var confirmMcpToolCalls: Boolean = true,
        var enabledTools: String = ToolCatalog.DEFAULT_ENABLED,
        var skillPaths: String = SkillRoot.DEFAULT_PATHS,
        var enabledSkills: String = "",
        var systemPrompt: String = "",
        var providerPreferences: MutableList<ProviderPreferenceState> = mutableListOf(),
        var mcpServers: MutableList<McpServerState> = mutableListOf(),
        var agents: MutableList<AgentRosterEntryState> = mutableListOf(),
        var conversationDefaults: ConversationDefaultsState = ConversationDefaultsState(),
        var summarizer: SummarizerState = SummarizerState(),
        var findInFilesBlockedPhrases: MutableList<String> = mutableListOf(),
        var usageDatabaseEnabled: Boolean = true,
        var tempoEnabled: Boolean = false,
        var tempoUrl: String = "",
    )

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    companion object {
        const val UNSET_INT = -1
        const val DEFAULT_MAX_ITERATIONS = 10
        const val DEFAULT_MAX_TOOL_OUTPUT_TOKENS = 500

        fun getInstance(project: Project): WorkspaceConfigurationState =
            project.getService(WorkspaceConfigurationState::class.java)
    }
}
