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
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "MCP Servers"

    private class Draft(
        var config: McpServerConfig,
        var enabled: Boolean,
        var restrictTools: Boolean,
        var toolsText: String,
    )

    private val listModel = DefaultListModel<Draft>()
    private val confirmBox = JBCheckBox("Confirm MCP tool calls before running", initialState.confirmMcpToolCalls)

    private val serverList =
        JBList(listModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer =
                object : ColoredListCellRenderer<Draft>() {
                    override fun customizeCellRenderer(
                        list: JList<out Draft>,
                        value: Draft,
                        index: Int,
                        selected: Boolean,
                        hasFocus: Boolean,
                    ) {
                        append(value.config.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                        val tag = if (value.enabled) "  enabled" else "  disabled"
                        append(tag, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                    }
                }
        }

    private var activeDraft: Draft? = null
    private var updating = false

    private val editButton = JButton("Edit…")
    private val removeButton = JButton("Remove")
    private val transportLabel = JBLabel()
    private val targetLabel = JBLabel()
    private val authLabel = JBLabel()
    private val enabledBox = JBCheckBox("Enable this server in this workspace")
    private val restrictToolsBox = JBCheckBox("Restrict to listed tool names (one per line)")
    private val toolsArea = JBTextArea(8, 36).apply { lineWrap = false }
    private val discoverButton = JButton("Discover Tools")

    override val component: JComponent = buildUi()

    init {
        initialState.mcpServers.forEach { entry ->
            val config =
                McpServerConfig(
                    name = entry.name,
                    command = entry.command.takeIf { it.isNotBlank() },
                    args = entry.args.toList(),
                    env = entry.env.toMap(),
                    url = entry.url.takeIf { it.isNotBlank() },
                    headers = entry.headers.toMap(),
                    tools = if (entry.restrictTools) entry.tools.toList() else null,
                    enabled = entry.enabled,
                    timeoutSeconds = entry.timeoutSeconds,
                )
            listModel.addElement(
                Draft(
                    config = config,
                    enabled = entry.enabled,
                    restrictTools = entry.restrictTools,
                    toolsText = entry.tools.joinToString("\n"),
                ),
            )
        }
        wireListeners()
        if (listModel.size() > 0) {
            serverList.selectedIndex = 0
        } else {
            loadSelection(null)
        }
    }

    override fun validate(): ValidationInfo? = null

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        commitCurrent()
        state.confirmMcpToolCalls = confirmBox.isSelected
        val updated = mutableListOf<WorkspaceConfigurationState.McpServerState>()
        for (index in 0 until listModel.size()) {
            val draft = listModel.getElementAt(index)
            val cfg = draft.config
            updated.add(
                WorkspaceConfigurationState.McpServerState(
                    name = cfg.name,
                    command = cfg.command.orEmpty(),
                    args = cfg.args.toMutableList(),
                    env = cfg.env.toMutableMap(),
                    url = cfg.url.orEmpty(),
                    headers = cfg.headers.toMutableMap(),
                    enabled = draft.enabled,
                    restrictTools = draft.restrictTools,
                    tools =
                        draft.toolsText
                            .lines()
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .toMutableList(),
                    timeoutSeconds = cfg.timeoutSeconds,
                ),
            )
        }
        state.mcpServers = updated
    }

    private fun buildUi(): JComponent {
        val top =
            panel {
                row { cell(confirmBox) }
            }.apply { border = JBUI.Borders.empty(4, 8, 8, 8) }

        val toolbar =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                add(JButton("Add…").apply { addActionListener { addMcpServer() } })
                add(editButton.apply { addActionListener { editSelectedServer() } })
                add(removeButton.apply { addActionListener { removeSelectedServer() } })
            }

        val left =
            JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                border = JBUI.Borders.empty(4)
                add(toolbar, BorderLayout.NORTH)
                add(JBScrollPane(serverList), BorderLayout.CENTER)
            }

        val right =
            panel {
                group("Server Connection") {
                    row("Transport:") { cell(transportLabel) }
                    row("Target:") { cell(targetLabel).align(AlignX.FILL) }
                    row("Headers / Env:") { cell(authLabel).align(AlignX.FILL) }
                }
                group("Workspace Preferences") {
                    row { cell(enabledBox) }
                    row { cell(restrictToolsBox) }
                    row {
                        scrollCell(toolsArea).align(AlignX.FILL)
                    }.rowComment("Leave unchecked to expose every tool the server offers.")
                    row { cell(discoverButton) }
                }
            }.apply { border = JBUI.Borders.empty(4, 12) }

        val split =
            JBSplitter(false, 0.34f).apply {
                firstComponent = left
                secondComponent = JBScrollPane(right).apply { border = JBUI.Borders.empty() }
            }

        return JPanel(BorderLayout()).apply {
            add(top, BorderLayout.NORTH)
            add(split, BorderLayout.CENTER)
        }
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
            toolsArea.isEnabled = restrictToolsBox.isSelected && activeDraft != null
            commitCurrent()
        }
        discoverButton.addActionListener { discoverSelectedTools() }
    }

    private fun commitCurrent() {
        if (updating) return
        val draft = activeDraft ?: return
        draft.enabled = enabledBox.isSelected
        draft.restrictTools = restrictToolsBox.isSelected
        draft.toolsText = toolsArea.text
    }

    private fun loadSelection(draft: Draft?) {
        updating = true
        try {
            activeDraft = draft
            val hasServer = draft != null
            editButton.isEnabled = hasServer
            removeButton.isEnabled = hasServer
            enabledBox.isEnabled = hasServer
            restrictToolsBox.isEnabled = hasServer
            discoverButton.isEnabled = hasServer
            if (draft == null) {
                transportLabel.text = "No MCP servers configured. Click Add… to create one."
                targetLabel.text = ""
                authLabel.text = ""
                toolsArea.text = ""
                toolsArea.isEnabled = false
                return
            }
            val server = draft.config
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
        commitCurrent()
        val dialog = AddMcpServerDialog()
        if (!dialog.showAndGet()) return
        val server = dialog.configuration()
        if (hasServerNamed(server.name, excludeIndex = -1)) {
            Messages.showErrorDialog(project, "A server named \"${server.name}\" already exists.", "Add MCP Server")
            return
        }
        val draft = Draft(config = server, enabled = true, restrictTools = false, toolsText = "")
        listModel.addElement(draft)
        serverList.selectedIndex = listModel.size() - 1
        discoverSelectedTools()
    }

    private fun editSelectedServer() {
        commitCurrent()
        val index = serverList.selectedIndex
        if (index < 0) return
        val draft = listModel.getElementAt(index)
        val dialog = AddMcpServerDialog(draft.config)
        if (!dialog.showAndGet()) return
        val updated = dialog.configuration()
        if (hasServerNamed(updated.name, excludeIndex = index)) {
            Messages.showErrorDialog(project, "A server named \"${updated.name}\" already exists.", "Edit MCP Server")
            return
        }
        draft.config = updated
        loadSelection(draft)
        serverList.repaint()
    }

    private fun removeSelectedServer() {
        val index = serverList.selectedIndex
        if (index < 0) return
        activeDraft = null
        listModel.removeElementAt(index)
        if (listModel.size() > 0) {
            serverList.selectedIndex = index.coerceAtMost(listModel.size() - 1)
        } else {
            loadSelection(null)
        }
    }

    private fun hasServerNamed(
        name: String,
        excludeIndex: Int,
    ): Boolean {
        for (index in 0 until listModel.size()) {
            if (index != excludeIndex && listModel.getElementAt(index).config.name == name) return true
        }
        return false
    }

    private fun discoverSelectedTools() {
        val draft = serverList.selectedValue ?: return
        val server = draft.config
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
}
