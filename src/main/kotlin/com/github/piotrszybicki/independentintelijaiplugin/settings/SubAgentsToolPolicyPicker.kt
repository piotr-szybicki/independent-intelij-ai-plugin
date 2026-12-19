package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentMcpSelection
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentToolPolicy
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpTool
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillCatalog
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages

internal object SubAgentsToolPolicyPicker {
    fun chooseSkills(
        project: Project,
        current: List<String>,
        onChosen: (MutableList<String>) -> Unit,
    ) {
        val discovered = runCatching { SkillCatalog.scan(project).skills }.getOrDefault(emptyList())
        if (discovered.isEmpty()) {
            Messages.showInfoMessage(
                project,
                "No skills were found in this workspace's configured skill paths.",
                "Select Skills",
            )
            return
        }
        val dialog = SkillSelectionDialog(project, discovered, current.toSet(), emptyMeansAll = false)
        if (!dialog.showAndGet()) return
        onChosen(dialog.selectedSkills.sorted().toMutableList())
    }

    fun chooseBuiltInTools(
        project: Project,
        current: List<String>,
        onChosen: (MutableList<String>) -> Unit,
    ) {
        val initial = resolveInitialBuiltInTools(project, current)
        val dialog = ToolSelectionDialog(project, initial)
        if (!dialog.showAndGet()) return
        onChosen(dialog.selectedTools.sorted().toMutableList())
    }

    fun chooseMcpTools(
        project: Project,
        current: List<String>,
        onChosen: (MutableList<String>) -> Unit,
    ) {
        var entries = emptyList<McpToolSelectionDialog.McpToolEntry>()
        val task =
            object : Task.Modal(project, "Loading MCP Tools", false) {
                override fun run(indicator: ProgressIndicator) {
                    indicator.isIndeterminate = true
                    entries =
                        runCatching {
                            McpService
                                .getInstance(project)
                                .allTools()
                                .filterIsInstance<McpTool>()
                                .map { tool ->
                                    McpToolSelectionDialog.McpToolEntry(
                                        serverName = tool.serverName,
                                        toolName = tool.toolName,
                                        qualifiedName = tool.name,
                                        description = tool.toolDescription,
                                    )
                                }
                        }.getOrDefault(emptyList())
                }

                override fun onSuccess() {
                    if (entries.isEmpty()) {
                        Messages.showInfoMessage(
                            project,
                            "No connected MCP tools were found. Configure and enable an MCP server first.",
                            "Select MCP Tools",
                        )
                        return
                    }
                    val preselected =
                        if (current.isEmpty()) {
                            emptySet()
                        } else {
                            entries
                                .filter { AgentMcpSelection.includes(current, it.serverName, it.qualifiedName) }
                                .mapTo(mutableSetOf()) { it.qualifiedName }
                        }
                    val dialog = McpToolSelectionDialog(project, entries, preselected)
                    if (!dialog.showAndGet()) return
                    onChosen(dialog.selectedTools.sorted().toMutableList())
                }
            }
        ProgressManager.getInstance().run(task)
    }

    fun summarizeSelection(
        items: List<String>,
        emptyText: String,
    ): String {
        if (items.isEmpty()) return emptyText
        val preview = items.take(3).joinToString(", ")
        val suffix = if (items.size > 3) " +${items.size - 3} more" else ""
        return "${items.size} selected ($preview$suffix)"
    }

    private fun resolveInitialBuiltInTools(
        project: Project,
        configured: List<String>,
    ): Set<String> {
        val defaults = ToolCatalog.parse(WorkspaceConfigurationState.getInstance(project).state.enabledTools)
        if (configured.isEmpty()) return defaults
        val policy = AgentToolPolicy.of(configured)
        val allNames = ToolCatalog.entries.map { it.name }
        val base =
            when {
                policy.saysNothing -> defaults
                policy.allowed != null || policy.takesAll || policy.denied.isNotEmpty() ->
                    allNames.filterTo(mutableSetOf()) { policy.keeps(it) }
                else -> defaults
            }
        return (base + policy.additions).filterTo(mutableSetOf()) { it !in policy.denied }
    }
}
