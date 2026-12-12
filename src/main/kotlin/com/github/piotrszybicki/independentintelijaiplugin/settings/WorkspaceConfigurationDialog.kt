package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelUsageDatabase
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.github.piotrszybicki.independentintelijaiplugin.toolWindow.ChatToolWindowFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import javax.swing.JComponent

class WorkspaceConfigurationDialog(
    private val project: Project,
) : DialogWrapper(project, true) {
    private val configurations = AgentConfigurations.getInstance(project)
    private val workspaceState = WorkspaceConfigurationState.getInstance(project).state
    private val tabs: List<WorkspaceConfigTab>
    private val tabbedPane = JBTabbedPane()

    init {
        // Ensure any one-time legacy import has run before reading workspaceState.
        configurations.conversationDefaults()
        val jsonText = configurations.text().orEmpty()
        tabs =
            listOf(
                ProvidersConfigTab(jsonText, workspaceState, ::reloadAllFromJson),
                SystemPromptConfigTab(project, workspaceState),
                McpConfigTab(project, workspaceState),
                SubAgentsConfigTab(project, jsonText, workspaceState),
                DefaultsConfigTab(project, workspaceState),
                SummarizerConfigTab(jsonText, workspaceState),
                IntegrationsConfigTab(project, jsonText, workspaceState, ::reloadAllFromJson),
            )
        title = "AICodingAgent — Workspace Configuration (${project.name})"
        setOKButtonText("Save")
        init()
    }

    override fun createCenterPanel(): JComponent {
        tabbedPane.removeAll()
        tabs.forEach { tab -> tabbedPane.addTab(tab.title, tab.component) }
        tabbedPane.preferredSize = JBUI.size(820, 560)
        return tabbedPane
    }

    override fun doValidate(): ValidationInfo? {
        for ((index, tab) in tabs.withIndex()) {
            val problem = tab.validate()
            if (problem != null) {
                tabbedPane.selectedIndex = index
                return problem
            }
        }
        return null
    }

    override fun doOKAction() {
        val previousDatabase = configurations.usageDatabase().database
        tabs.forEach { it.applyTo(workspaceState) }
        workspaceState.initializedFromAppDefaults = true
        val updatedDatabase = configurations.usageDatabase().database
        if (previousDatabase != updatedDatabase) {
            ModelUsageDatabase.close()
        }
        McpService.getInstance(project).reload()
        ChatToolWindowFactory.refreshProviderBars()
        super.doOKAction()
    }

    private fun reloadAllFromJson() {
        val jsonText = configurations.text().orEmpty()
        tabs.forEach { it.reloadFromJson(jsonText) }
    }
}
