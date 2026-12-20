package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelUsageDatabase
import com.github.piotrszybicki.independentintelijaiplugin.logging.TempoSpanSender
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.github.piotrszybicki.independentintelijaiplugin.toolWindow.ChatToolWindowFactory
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import java.awt.event.ActionEvent
import java.nio.file.Files
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JComponent

class WorkspaceConfigurationDialog(
    private val project: Project,
) : DialogWrapper(project, true) {
    private val configurations = AgentConfigurations.getInstance(project)
    private val workspaceState = WorkspaceConfigurationState.getInstance(project).state
    private var tabs: List<WorkspaceConfigTab> = emptyList()
    private val tabbedPane = JBTabbedPane()

    init {
        configurations.conversationDefaults()
        tabs = buildTabs(configurations.text().orEmpty(), workspaceState)
        title = "AICodingAgent — Workspace Configuration (${project.name})"
        setOKButtonText("Save")
        init()
    }

    override fun createCenterPanel(): JComponent {
        populateTabs(selectedIndex = 0)
        tabbedPane.preferredSize = JBUI.size(720, 540)
        return tabbedPane
    }

    override fun createLeftSideActions(): Array<Action> =
        arrayOf(
            object : AbstractAction("Import…") {
                override fun actionPerformed(e: ActionEvent?) = importConfiguration()
            },
            object : AbstractAction("Export…") {
                override fun actionPerformed(e: ActionEvent?) = exportConfiguration()
            },
        )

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
        val previousTempo = configurations.tempo().tempo
        tabs.forEach { it.applyTo(workspaceState) }
        workspaceState.initializedFromAppDefaults = true
        val updatedDatabase = configurations.usageDatabase().database
        if (previousDatabase != updatedDatabase) {
            ModelUsageDatabase.close()
        }
        val updatedTempo = configurations.tempo().tempo
        if (previousTempo != updatedTempo) {
            TempoSpanSender.resetBackoff()
        }
        McpService.getInstance(project).reload()
        ChatToolWindowFactory.refreshProviderBars()
        super.doOKAction()
    }

    private fun buildTabs(
        jsonText: String,
        state: WorkspaceConfigurationState.State,
    ): List<WorkspaceConfigTab> =
        listOf(
            ProvidersConfigTab(jsonText, state, ::reloadAllFromJson),
            SystemPromptConfigTab(state),
            McpConfigTab(project, state),
            SubAgentsConfigTab(project, jsonText, state),
            DefaultsConfigTab(project, state),
            SummarizerConfigTab(jsonText, state),
            IntegrationsConfigTab(project, jsonText, state, ::reloadAllFromJson),
        )

    private fun populateTabs(selectedIndex: Int) {
        tabbedPane.removeAll()
        tabs.forEach { tab -> tabbedPane.addTab(tab.title, tab.component) }
        if (tabs.isNotEmpty()) {
            tabbedPane.selectedIndex = selectedIndex.coerceIn(0, tabs.lastIndex)
        }
    }

    private fun reloadAllFromJson() {
        val jsonText = configurations.text().orEmpty()
        tabs.forEach { it.reloadFromJson(jsonText) }
    }

    private fun exportConfiguration() {
        val problem = doValidate()
        if (problem != null) {
            Messages.showErrorDialog(project, problem.message, "Export Workspace Configuration")
            return
        }
        val snapshot =
            WorkspaceConfigurationState.State(
                initializedFromAppDefaults = true,
                activeConfiguration = workspaceState.activeConfiguration,
                activeModel = workspaceState.activeModel,
            )
        tabs.forEach { it.applyTo(snapshot) }
        val descriptor =
            FileSaverDescriptor(
                "Export Workspace Configuration",
                "Choose where to save the workspace configuration JSON.",
                "json",
            )
        val wrapper =
            FileChooserFactory
                .getInstance()
                .createSaveFileDialog(descriptor, project)
                .save(DEFAULT_EXPORT_FILE) ?: return
        runCatching {
            Files.writeString(wrapper.file.toPath(), WorkspaceConfigurationExport.toJson(snapshot))
        }.onSuccess {
            Messages.showInfoMessage(
                project,
                "Workspace configuration exported to:\n${wrapper.file.absolutePath}",
                "Export Workspace Configuration",
            )
        }.onFailure { error ->
            Messages.showErrorDialog(
                project,
                "Could not export configuration: ${error.message}",
                "Export Workspace Configuration",
            )
        }
    }

    private fun importConfiguration() {
        val descriptor =
            FileChooserDescriptorFactory
                .createSingleFileDescriptor("json")
                .withTitle("Import Workspace Configuration")
                .withDescription("Select a previously exported workspace configuration JSON file.")
        val chosen = FileChooser.chooseFile(descriptor, project, null) ?: return
        val imported =
            runCatching {
                val text = Files.readString(chosen.toNioPath())
                WorkspaceConfigurationExport.fromJson(text)
            }.getOrElse { error ->
                Messages.showErrorDialog(
                    project,
                    error.message ?: error.toString(),
                    "Import Workspace Configuration",
                )
                return
            }
        val currentTab = tabbedPane.selectedIndex
        tabs = buildTabs(configurations.text().orEmpty(), imported)
        populateTabs(currentTab)
        Messages.showInfoMessage(
            project,
            "Configuration loaded into the dialog. Review your tabs and click Save to apply.",
            "Import Workspace Configuration",
        )
    }

    private companion object {
        const val DEFAULT_EXPORT_FILE = "ai-coding-agent-workspace.json"
    }
}
