package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelUsageDatabase
import com.github.piotrszybicki.independentintelijaiplugin.logging.TempoTraceExporter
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
import com.intellij.ui.components.JBTextField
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
    private val tavilyStatusLabel = JBLabel()
    private val databaseUrlLabel = JBLabel()
    private val databaseEnabledBox =
        JBCheckBox("Enable MySQL usage logging in this workspace", initialState.usageDatabaseEnabled)
    private val tempoUrlField =
        JBTextField(initialState.tempoUrl).apply {
            emptyText.text = TempoConfig.DEFAULT_URL
        }
    private val tempoEnabledBox =
        JBCheckBox("Enable Tempo tracing in this workspace", initialState.tempoEnabled)
    private val tempoJsonStatusLabel = JBLabel()
    private val blockedPhrasesArea =
        JBTextArea(initialState.findInFilesBlockedPhrases.joinToString("\n"), 7, 42).apply { lineWrap = false }

    private var currentDatabaseUrl: String = ""
    private var currentTempoFromJson: TempoConfig = TempoConfig.OFF

    override val component: JComponent = buildUi()

    init {
        reloadFromJson(initialJsonText)
    }

    override fun validate(): ValidationInfo? {
        if (tempoEnabledBox.isSelected) {
            val candidate = effectiveTempoUrl()
            TempoConfig.validateUrl(candidate)?.let { return ValidationInfo(it, tempoUrlField) }
        }
        return null
    }

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        state.usageDatabaseEnabled = databaseEnabledBox.isSelected
        state.tempoEnabled = tempoEnabledBox.isSelected
        state.tempoUrl = tempoUrlField.text.trim()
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

        val tempo = runCatching { TempoConfig.parse(jsonText) }.getOrNull()
        currentTempoFromJson = tempo ?: TempoConfig.OFF
        tempoJsonStatusLabel.text =
            when {
                tempo == null -> "Invalid tempo section in JSON"
                tempo.url.isBlank() -> "Not configured in auth JSON (defaults to ${TempoConfig.DEFAULT_URL})"
                else -> "Configured in auth JSON (${tempo.url})"
            }
        tempoUrlField.emptyText.text = currentTempoFromJson.url.ifBlank { TempoConfig.DEFAULT_URL }
    }

    private fun buildUi(): JComponent {
        val content =
            panel {
                group("Shared Auth JSON (\$${AgentConfiguration.PATH_ENV_VAR})") {
                    row("File path:") { cell(authPathLabel).align(AlignX.FILL) }
                    row("Status:") { cell(authStatusLabel).align(AlignX.FILL) }
                    row("Providers:") { cell(providersCountLabel) }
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
                group("Tracing (Grafana Tempo)") {
                    row("OTLP/HTTP URL:") {
                        cell(tempoUrlField).align(AlignX.FILL)
                    }.rowComment("Leave blank to use auth JSON or default (${TempoConfig.DEFAULT_URL}).")
                    row("Auth JSON:") { cell(tempoJsonStatusLabel).align(AlignX.FILL) }
                    row { cell(tempoEnabledBox) }
                    row {
                        button("Test Tempo Connection") { testTempoConnection() }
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

    private fun effectiveTempoUrl(): String =
        tempoUrlField.text
            .trim()
            .ifBlank { currentTempoFromJson.url }
            .ifBlank { TempoConfig.DEFAULT_URL }

    private fun testTempoConnection() {
        val url = effectiveTempoUrl()
        val serviceName = currentTempoFromJson.serviceName
        ProgressManager.getInstance().run(
            object : Task.Modal(project, "Connecting to Tempo", true) {
                var report = ""

                override fun run(indicator: ProgressIndicator) {
                    indicator.isIndeterminate = true
                    report = TempoTraceExporter.test(url, serviceName)
                }

                override fun onSuccess() = Messages.showInfoMessage(project, report, "Tempo Connection")
            },
        )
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
