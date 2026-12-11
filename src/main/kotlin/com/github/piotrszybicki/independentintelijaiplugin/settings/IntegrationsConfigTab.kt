package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelUsageDatabase
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
import com.github.piotrszybicki.independentintelijaiplugin.tools.tavilyToken
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import javax.swing.JComponent

internal class IntegrationsConfigTab(
    private val project: Project,
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
    private val onReloadJson: () -> Unit,
) : WorkspaceConfigTab {
    override val title: String = "Integrations & Auth"

    private val authPathLabel = JBLabel()
    private val authStatusLabel = JBLabel()
    private val providersCountLabel = JBLabel()
    private val mcpCountLabel = JBLabel()
    private val tavilyStatusLabel = JBLabel()
    private val databaseUrlLabel = JBLabel()
    private val databaseEnabledBox =
        JBCheckBox("Enable MySQL usage logging in this workspace", initialState.usageDatabaseEnabled)
    private val blockedPhrasesArea =
        JBTextArea(initialState.findInFilesBlockedPhrases.joinToString("\n"), 7, 42).apply { lineWrap = false }

    private var currentDatabaseUrl: String = ""

    override val component: JComponent = buildUi()

    init {
        reloadFromJson(initialJsonText)
    }

    override fun validate(): ValidationInfo? = null

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        state.usageDatabaseEnabled = databaseEnabledBox.isSelected
        state.findInFilesBlockedPhrases =
            blockedPhrasesArea.text
                .lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .toMutableList()
    }

    override fun reloadFromJson(jsonText: String) {
        val configurations = AgentConfigurations.getInstance(project)
        authPathLabel.text = configurations.path?.toString() ?: "(\$${AgentConfiguration.PATH_ENV_VAR} not set)"
        val problem = configurations.unavailableReason
        if (problem != null) {
            authStatusLabel.text = problem
            authStatusLabel.foreground = JBColor.namedColor("Label.errorForeground", JBColor.RED)
        } else {
            authStatusLabel.text = "Readable and valid"
            authStatusLabel.foreground = UIUtil.getLabelForeground()
        }

        val providers = runCatching { AgentConfiguration.parseAll(jsonText) }.getOrDefault(emptyList())
        providersCountLabel.text = "${providers.size} configured"

        val mcpServers = runCatching { McpServerConfig.parseSettings(jsonText) }.getOrDefault(emptyList())
        mcpCountLabel.text = "${mcpServers.size} configured"

        val tavily = runCatching { tavilyToken(jsonText) }.getOrNull()
        tavilyStatusLabel.text =
            when {
                tavily == null -> "Invalid tavily section in JSON"
                tavily.isBlank() -> "Not configured"
                else -> "Configured"
            }

        val db = runCatching { UsageDatabaseConfig.parse(jsonText) }.getOrNull()
        currentDatabaseUrl = db?.url.orEmpty()
        databaseUrlLabel.text =
            if (currentDatabaseUrl.isBlank()) "Not configured in auth JSON" else "Configured in auth JSON"
    }

    private fun buildUi(): JComponent {
        val content =
            panel {
                group("Shared Auth JSON (\$${AgentConfiguration.PATH_ENV_VAR})") {
                    row("File path:") { cell(authPathLabel).align(AlignX.FILL) }
                    row("Status:") { cell(authStatusLabel).align(AlignX.FILL) }
                    row("Providers:") { cell(providersCountLabel) }
                    row("MCP servers:") { cell(mcpCountLabel) }
                    row("Tavily web search:") { cell(tavilyStatusLabel) }
                    row {
                        button("Reload Auth JSON") { onReloadJson() }
                    }
                }
                group("Usage Database (MySQL)") {
                    row("Connection URL:") { cell(databaseUrlLabel).align(AlignX.FILL) }
                    row { cell(databaseEnabledBox) }
                    row {
                        button("Test MySQL Connection") { testDatabaseConnection() }
                    }
                }
                group("Find in Files") {
                    row("Blocked phrases:") {
                        scrollCell(blockedPhrasesArea).align(AlignX.FILL)
                    }.rowComment("One phrase per line. Queries matching these phrases are rejected in this workspace.")
                }
            }.apply { border = JBUI.Borders.empty(8, 12) }

        return JBScrollPane(content).apply { border = JBUI.Borders.empty() }
    }

    private fun testDatabaseConnection() {
        if (currentDatabaseUrl.isBlank()) {
            Messages.showInfoMessage(
                project,
                "No database URL is configured in ${AgentConfiguration.FILE_NAME}.",
                "MySQL Connection",
            )
            return
        }
        val url = currentDatabaseUrl
        ProgressManager.getInstance().run(
            object : Task.Modal(project, "Connecting to MySQL", true) {
                var report = ""

                override fun run(indicator: ProgressIndicator) {
                    indicator.isIndeterminate = true
                    report = ModelUsageDatabase.test(url)
                }

                override fun onSuccess() = Messages.showInfoMessage(project, report, "MySQL Connection")
            },
        )
    }
}
