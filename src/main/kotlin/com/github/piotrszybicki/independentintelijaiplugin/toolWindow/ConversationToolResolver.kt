package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentCatalog
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentMcpSelection
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentToolPolicy
import com.github.piotrszybicki.independentintelijaiplugin.agents.DelegateToAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.changes.ChangeSessionService
import com.github.piotrszybicki.independentintelijaiplugin.changes.ChangeTrackingTool
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpTool
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationDefaultsConfig
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.github.piotrszybicki.independentintelijaiplugin.settings.allowsDelegation
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.intellij.openapi.project.Project

internal class ConversationToolResolver(
    private val source: Source,
) {
    class Source(
        val builtInTools: List<AICodingAgentTool>,
        val conversationDefaults: () -> ConversationDefaultsConfig,
        val enabledBuiltInDefaults: () -> List<AICodingAgentTool>,
        val allMcpTools: () -> List<AICodingAgentTool>,
        val enabledMcpTools: (List<String>?) -> List<AICodingAgentTool>,
        val wrapTools: (List<AICodingAgentTool>) -> List<AICodingAgentTool> = { it },
        val createDelegateTool: () -> AICodingAgentTool? = { null },
    )

    constructor(
        project: Project,
        builtInTools: List<AICodingAgentTool>,
        mcp: McpService,
        changeSession: ChangeSessionService,
        prepareHandoff: (AgentDefinition, String) -> String,
    ) : this(
        Source(
            builtInTools = builtInTools,
            conversationDefaults = { AgentConfigurations.getInstance(project).conversationDefaults().defaults },
            enabledBuiltInDefaults = { ToolCatalog.enabledIn(project, builtInTools) },
            allMcpTools = { mcp.allTools() },
            enabledMcpTools = { configured -> mcp.enabledTools(configured ?: mcp.configuredDefaultTools()) },
            wrapTools = { tools -> ChangeTrackingTool.wrapAll(tools, changeSession) },
            createDelegateTool = {
                DelegateToAgentTool(
                    agents = { AgentCatalog.all(project) },
                    prepare = prepareHandoff,
                )
            },
        ),
    )

    fun resolveActiveTools(
        conversationTools: ConversationTools,
        activeAgent: AgentDefinition?,
    ): List<AICodingAgentTool> {
        val defaults = source.conversationDefaults()
        val selected =
            if (conversationTools.overridden) {
                val wanted = conversationTools.toolNames + conversationTools.mcpToolNames
                (source.builtInTools + source.allMcpTools()).filter { it.name in wanted }
            } else {
                selectAgentTools(defaultTools(defaults), activeAgent)
            }
        val tracked = source.wrapTools(selected)
        if (!conversationTools.allowsDelegation(defaults.tools, activeAgent != null)) return tracked
        val delegate = source.createDelegateTool() ?: return tracked
        return tracked + delegate
    }

    fun inheritedTools(activeAgent: AgentDefinition?): ConversationTools {
        val defaults = source.conversationDefaults()
        val selected = selectAgentTools(defaultTools(defaults), activeAgent).map { it.name }
        val builtInNames = source.builtInTools.mapTo(mutableSetOf()) { it.name }
        val delegateNames =
            if (ConversationTools.INHERIT.allowsDelegation(defaults.tools, activeAgent != null)) {
                listOf("delegate_to_agent")
            } else {
                emptyList()
            }
        return ConversationTools(
            tools = selected.filter { it in builtInNames } + delegateNames,
            mcpTools = selected.filter { it !in builtInNames },
        )
    }

    fun defaultConversationTools(): ConversationTools = ConversationTools(skills = source.conversationDefaults().skills)

    fun describeActive(
        conversationTools: ConversationTools,
        activeAgent: AgentDefinition?,
    ): String? = if (conversationTools.isCustom) conversationTools.describe() else activeAgent?.tools?.describe()

    private class DefaultTools(
        val everything: List<AICodingAgentTool>,
        val enabled: List<AICodingAgentTool>,
    )

    private fun defaultTools(defaults: ConversationDefaultsConfig): DefaultTools {
        val mcpTools = source.allMcpTools()
        val enabledBuiltIn =
            defaults.tools
                ?.toSet()
                ?.let { names -> source.builtInTools.filter { it.name in names } }
                ?: source.enabledBuiltInDefaults()
        val enabledMcp = source.enabledMcpTools(defaults.mcpTools)
        return DefaultTools(source.builtInTools + mcpTools, enabledBuiltIn + enabledMcp)
    }

    private fun selectAgentTools(
        defaults: DefaultTools,
        activeAgent: AgentDefinition?,
    ): List<AICodingAgentTool> {
        val selected =
            (activeAgent?.tools ?: AgentToolPolicy.INHERIT)
                .select(everything = defaults.everything, enabledInSettings = defaults.enabled)
        val selectors = activeAgent?.mcpTools ?: return selected
        return selected.filterNot { it is McpTool } +
            defaults.everything
                .filterIsInstance<McpTool>()
                .filter { AgentMcpSelection.includes(selectors, it.serverName, it.name) }
    }
}
