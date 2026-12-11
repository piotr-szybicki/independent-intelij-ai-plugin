package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpServerConfig
import com.github.piotrszybicki.independentintelijaiplugin.mcp.McpService
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel

internal class McpConfigTab(
    private val project: Project,
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
    private val onReloadJson: () -> Unit,
) : WorkspaceConfigTab {
    override val title: String = "MCP Servers"

    private class Draft(
        var enabled: Boolean,
        var restrictTools: Boolean,
        var toolsText: String,
    )

    private var servers: List<McpServerConfig> = parseServers(initialJsonText)
    private val drafts: MutableMap<String, Draft> = mutableMapOf()
    private val listModel = DefaultListModel<McpServerConfig>()
    private val confirmBox = JBCheckBox("Confirm MCP tool calls before running", initialState.confirmMcpToolCalls)

    private val serverList =
        JBList(listModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer =
                object : ColoredListCellRenderer<McpServerConfig>() {
                    override fun customizeCellRenderer(
                        list: JList<out McpServerConfig>,
                        value: McpServerConfig,
                        index: Int,
                        selected: Boolean,
                        hasFocus: Boolean,
                    ) {
                        val enabled = drafts[value.name]?.enabled ?: value.enabled
                        append(value.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                        val tag = if (enabled) "  enabled" else "  disabled"
                        append(tag, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                    }
                }
        }

    private var activeServer: String? = null
    private var updating = false

    private val transportLabel = JBLabel()
    private val targetLabel = JBLabel()
    private val authLabel = JBLabel()
    private val enabledBox = JBCheckBox("Enable this server in this workspace")
    private val restrictToolsBox = JBCheckBox("Restrict to listed tool names (one per line)")
    private val toolsArea = JBTextArea(8, 36).apply { lineWrap = false }

    override val component: JComponent = buildUi()

    init {
        seedDrafts(initialState)
        refillList()
        wireListeners()
        if (listModel.size() > 0) {
            serverList.selectedIndex = 0
        }
    }

    override fun validate(): ValidationInfo? = null

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        commitCurrent()
        state.confirmMcpToolCalls = confirmBox.isSelected
        state.mcpServerPreferences =
            drafts.entries
                .map { (name, draft) ->
                    WorkspaceConfigurationState.McpServerPreferenceState(
                        serverName = name,
                        enabled = draft.enabled,
                        restrictTools = draft.restrictTools,
                        tools =
                            draft.toolsText
                                .lines()
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .distinct()
                                .toMutableList(),
                    )
                }.toMutableList()
    }

    override fun reloadFromJson(jsonText: String) {
        commitCurrent()
        val previous = activeServer
        servers = parseServers(jsonText)
        for (server in servers) {
            drafts.putIfAbsent(server.name, defaultDraft(server))
        }
        refillList()
        val index = servers.indexOfFirst { it.name == previous }.takeIf { it >= 0 } ?: 0
        if (listModel.size() > 0) {
            serverList.selectedIndex = index
            loadSelection(serverList.selectedValue)
        } else {
            loadSelection(null)
        }
    }

    private fun buildUi(): JComponent {
        val top =
            panel {
                row { cell(confirmBox) }
            }.apply { border = JBUI.Borders.empty(4, 8, 8, 8) }

        val toolbar =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                add(JButton("Add MCP Server…").apply { addActionListener { addMcpServer() } })
            }

        val left =
            JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                border = JBUI.Borders.empty(4)
                add(toolbar, BorderLayout.NORTH)
                add(JBScrollPane(serverList), BorderLayout.CENTER)
            }

        val right =
            panel {
                group("Server Connection (from Auth JSON)") {
                    row("Transport:") { cell(transportLabel) }
                    row("Target:") { cell(targetLabel).align(AlignX.FILL) }
                    row("Auth / Env:") { cell(authLabel).align(AlignX.FILL) }
                }
                group("Workspace Preferences") {
                    row { cell(enabledBox) }
                    row { cell(restrictToolsBox) }
                    row {
                        scrollCell(toolsArea).align(AlignX.FILL)
                    }.rowComment("Leave unchecked to expose every tool the server offers.")
                    row {
                        button("Discover Tools") { discoverSelectedTools() }
                    }
                }
            }.apply { border = JBUI.Borders.empty(4, 12) }

        val split =
            JBSplitter(false, 0.32f).apply {
                firstComponent = left
                secondComponent = JBScrollPane(right).apply { border = JBUI.Borders.empty() }
            }

        return JPanel(BorderLayout()).apply {
            add(top, BorderLayout.NORTH)
            add(split, BorderLayout.CENTER)
        }
    }

    private fun seedDrafts(state: WorkspaceConfigurationState.State) {
        val byName = state.mcpServerPreferences.associateBy { it.serverName }
        for (server in servers) {
            val pref = byName[server.name]
            drafts[server.name] =
                if (pref != null) {
                    Draft(
                        enabled = pref.enabled,
                        restrictTools = pref.restrictTools,
                        toolsText = pref.tools.joinToString("\n"),
                    )
                } else {
                    defaultDraft(server)
                }
        }
    }

    private fun refillList() {
        listModel.clear()
        servers.forEach { listModel.addElement(it) }
    }

    private fun wireListeners() {
        serverList.addListSelectionListener { event ->
            if (event.valueIsAdjusting) return@addListSelectionListener
            commitCurrent()
            loadSelection(serverList.selectedValue)
        }
        enabledBox.addActionListener {
            commitCurrent()
            serverList.repaint()
        }
        restrictToolsBox.addActionListener {
            toolsArea.isEnabled = restrictToolsBox.isSelected && activeServer != null
            commitCurrent()
        }
    }

    private fun commitCurrent() {
        if (updating) return
        val name = activeServer ?: return
        val draft = drafts[name] ?: return
        draft.enabled = enabledBox.isSelected
        draft.restrictTools = restrictToolsBox.isSelected
        draft.toolsText = toolsArea.text
    }

    private fun loadSelection(server: McpServerConfig?) {
        updating = true
        try {
            activeServer = server?.name
            val hasServer = server != null
            enabledBox.isEnabled = hasServer
            restrictToolsBox.isEnabled = hasServer
            if (server == null) {
                transportLabel.text = "No MCP servers defined in auth JSON."
                targetLabel.text = ""
                authLabel.text = ""
                toolsArea.text = ""
                toolsArea.isEnabled = false
                return
            }
            val draft = drafts.getOrPut(server.name) { defaultDraft(server) }
            transportLabel.text = if (server.isStdio) "stdio" else "HTTP"
            targetLabel.text = server.target
            authLabel.text =
                if (server.isStdio) {
                    "${server.env.size} env var(s)"
                } else {
                    "${server.headers.size} header(s)"
                }
            enabledBox.isSelected = draft.enabled
            restrictToolsBox.isSelected = draft.restrictTools
            toolsArea.text = draft.toolsText
            toolsArea.isEnabled = draft.restrictTools
        } finally {
            updating = false
        }
    }

    private fun addMcpServer() {
        val dialog = AddMcpServerDialog()
        if (!dialog.showAndGet()) return
        val server = dialog.configuration()
        try {
            McpAuthJsonWriter.addServer(project, server)
        } catch (e: Exception) {
            Messages.showErrorDialog(project, e.message ?: e.toString(), "Add MCP Server")
            return
        }
        onReloadJson()
        val index = servers.indexOfFirst { it.name == server.name }
        if (index >= 0) {
            serverList.selectedIndex = index
            discoverSelectedTools()
        }
    }

    private fun discoverSelectedTools() {
        val server = serverList.selectedValue ?: return
        ProgressManager.getInstance().run(
            object : Task.Modal(project, "Discovering MCP Tools for ${server.name}", false) {
                private var result: McpService.Companion.ProbeToolsResult? = null

                override fun run(indicator: ProgressIndicator) {
                    indicator.isIndeterminate = true
                    result = McpService.probeTools(project, listOf(server)).firstOrNull()
                }

                override fun onSuccess() {
                    val found = result ?: return
                    if (found.error != null) {
                        Messages.showErrorDialog("Tool discovery failed: ${found.error}", "MCP Server")
                        return
                    }
                    val names = found.tools.map { it.name }
                    restrictToolsBox.isSelected = true
                    toolsArea.isEnabled = true
                    toolsArea.text = names.joinToString("\n")
                    commitCurrent()
                    Messages.showInfoMessage(
                        "Discovered ${names.size} tool(s) on ${server.name}.",
                        "MCP Server",
                    )
                }
            },
        )
    }

    private fun defaultDraft(server: McpServerConfig): Draft =
        Draft(
            enabled = server.enabled,
            restrictTools = server.tools != null,
            toolsText = server.tools.orEmpty().joinToString("\n"),
        )

    private fun parseServers(text: String): List<McpServerConfig> =
        runCatching { McpServerConfig.parseSettings(text) }.getOrDefault(emptyList())
}
