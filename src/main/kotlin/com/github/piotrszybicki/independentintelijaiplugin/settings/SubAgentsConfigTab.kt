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
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.JBSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants

internal class SubAgentsConfigTab(
    private val project: Project,
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "Sub-Agents"

    private class Draft(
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

    private var providerNames: List<String> = parseProviderNames(initialJsonText)
    private val listModel = DefaultListModel<Draft>()
    private val agentList =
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
                        append(
                            value.name.ifBlank { "(unnamed agent)" },
                            SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES,
                        )
                        if (value.description.isNotBlank()) {
                            append("  ${value.description.take(40)}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                        }
                    }
                }
        }

    private var activeDraft: Draft? = null
    private var updating = false

    private val nameField = JBTextField(24)
    private val descriptionField = JBTextField(32)
    private val providerCombo = ComboBox<String>()
    private val modelField = JBTextField(24)
    private val toolsSummaryLabel = JBLabel()
    private val chooseToolsButton = JButton("Choose Tools…")
    private val inheritToolsButton = JButton("Inherit Defaults")
    private val overrideMcpBox = JBCheckBox("Override MCP tools")
    private val mcpToolsSummaryLabel = JBLabel()
    private val chooseMcpToolsButton = JButton("Choose MCP Tools…")
    private val clearMcpToolsButton = JButton("None")
    private val skillsSummaryLabel = JBLabel()
    private val chooseSkillsButton = JButton("Choose Skills…")
    private val clearSkillsButton = JButton("None")
    private val promptArea =
        JBTextArea(11, 40).apply {
            lineWrap = true
            wrapStyleWord = true
            font = JBUI.Fonts.label()
            margin = JBUI.insets(8, 10)
            emptyText.text = "Describe this agent's role, instructions, and boundaries…"
        }

    override val component: JComponent = buildUi()

    init {
        refillProviderCombo()
        initialState.agents.forEach { entry ->
            listModel.addElement(
                Draft(
                    name = entry.name,
                    description = entry.description,
                    prompt = entry.prompt,
                    tools = entry.tools.toMutableList(),
                    overrideMcpTools = entry.overrideMcpTools,
                    mcpTools = entry.mcpTools.toMutableList(),
                    skills = entry.skills.toMutableList(),
                    configurationName = entry.configurationName,
                    model = entry.model,
                ),
            )
        }
        wireListeners()
        if (listModel.size() > 0) {
            agentList.selectedIndex = 0
        } else {
            loadDraft(null)
        }
    }

    override fun validate(): ValidationInfo? {
        commitCurrent()
        val seen = mutableSetOf<String>()
        for (index in 0 until listModel.size()) {
            val draft = listModel.getElementAt(index)
            val trimmed = draft.name.trim()
            if (trimmed.isEmpty()) {
                agentList.selectedIndex = index
                return ValidationInfo("Each sub-agent must have a name.", nameField)
            }
            if (!seen.add(trimmed)) {
                agentList.selectedIndex = index
                return ValidationInfo("Duplicate sub-agent name \"$trimmed\".", nameField)
            }
        }
        return null
    }

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        commitCurrent()
        val updated = mutableListOf<WorkspaceConfigurationState.AgentRosterEntryState>()
        for (index in 0 until listModel.size()) {
            val draft = listModel.getElementAt(index)
            updated.add(
                WorkspaceConfigurationState.AgentRosterEntryState(
                    name = draft.name.trim(),
                    description = draft.description.trim(),
                    prompt = draft.prompt.trim(),
                    tools = cleanList(draft.tools),
                    overrideMcpTools = draft.overrideMcpTools,
                    mcpTools = cleanList(draft.mcpTools),
                    skills = cleanList(draft.skills),
                    configurationName = draft.configurationName.trim(),
                    model = draft.model.trim(),
                ),
            )
        }
        state.agents = updated
    }

    override fun reloadFromJson(jsonText: String) {
        commitCurrent()
        providerNames = parseProviderNames(jsonText)
        refillProviderCombo()
        loadDraft(activeDraft)
    }

    private fun buildUi(): JComponent {
        val toolbar =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                add(JButton("Add").apply { addActionListener { addAgent() } })
                add(JButton("Duplicate").apply { addActionListener { duplicateAgent() } })
                add(JButton("Remove").apply { addActionListener { removeAgent() } })
            }
        val left =
            JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                border = JBUI.Borders.empty(4)
                add(toolbar, BorderLayout.NORTH)
                add(JBScrollPane(agentList), BorderLayout.CENTER)
            }
        val right =
            panel {
                row("Name:") { cell(nameField).align(AlignX.FILL) }
                row("Description:") { cell(descriptionField).align(AlignX.FILL) }
                row("Provider:") { cell(providerCombo).align(AlignX.FILL) }
                row("Model override:") { cell(modelField).align(AlignX.FILL) }
                row("Built-in tools:") {
                    cell(toolsSummaryLabel)
                    cell(chooseToolsButton)
                    cell(inheritToolsButton)
                }
                row { cell(overrideMcpBox) }
                indent {
                    row("MCP tools:") {
                        cell(mcpToolsSummaryLabel)
                        cell(chooseMcpToolsButton)
                        cell(clearMcpToolsButton)
                    }
                }
                row("Skills:") {
                    cell(skillsSummaryLabel)
                    cell(chooseSkillsButton)
                    cell(clearSkillsButton)
                }
                group("System Prompt") {
                    row {
                        cell(
                            JBScrollPane(promptArea).apply {
                                border = JBUI.Borders.customLine(JBColor.border(), 1)
                                horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
                                preferredSize = JBUI.size(0, 200)
                                minimumSize = JBUI.size(0, 140)
                            },
                        ).align(Align.FILL)
                    }.resizableRow()
                        .rowComment("Sent as the system instructions whenever this sub-agent handles a task.")
                }
            }.apply { border = JBUI.Borders.empty(4, 12) }

        return JBSplitter(false, 0.30f).apply {
            firstComponent = left
            secondComponent = JBScrollPane(right).apply { border = JBUI.Borders.empty() }
        }
    }

    private fun wireListeners() {
        agentList.addListSelectionListener { event ->
            if (event.valueIsAdjusting) return@addListSelectionListener
            commitCurrent()
            loadDraft(agentList.selectedValue)
        }
        chooseToolsButton.addActionListener { chooseBuiltInTools() }
        inheritToolsButton.addActionListener {
            val draft = activeDraft ?: return@addActionListener
            draft.tools = mutableListOf()
            refreshToolSummaries(draft)
        }
        overrideMcpBox.addActionListener {
            val draft = activeDraft ?: return@addActionListener
            draft.overrideMcpTools = overrideMcpBox.isSelected
            refreshToolSummaries(draft)
        }
        chooseMcpToolsButton.addActionListener { chooseMcpTools() }
        clearMcpToolsButton.addActionListener {
            val draft = activeDraft ?: return@addActionListener
            draft.overrideMcpTools = true
            draft.mcpTools = mutableListOf()
            overrideMcpBox.isSelected = true
            refreshToolSummaries(draft)
        }
        chooseSkillsButton.addActionListener { chooseSkills() }
        clearSkillsButton.addActionListener {
            val draft = activeDraft ?: return@addActionListener
            draft.skills = mutableListOf()
            refreshToolSummaries(draft)
        }
    }

    private fun chooseSkills() {
        val draft = activeDraft ?: return
        val discovered = runCatching { SkillCatalog.scan(project).skills }.getOrDefault(emptyList())
        if (discovered.isEmpty()) {
            Messages.showInfoMessage(
                project,
                "No skills were found in this workspace's configured skill paths.",
                "Select Skills",
            )
            return
        }
        val dialog = SkillSelectionDialog(project, discovered, draft.skills.toSet(), emptyMeansAll = false)
        if (!dialog.showAndGet()) return
        draft.skills = dialog.selectedSkills.sorted().toMutableList()
        refreshToolSummaries(draft)
    }

    private fun chooseBuiltInTools() {
        val draft = activeDraft ?: return
        val initial = resolveInitialBuiltInTools(draft.tools)
        val dialog = ToolSelectionDialog(project, initial)
        if (!dialog.showAndGet()) return
        draft.tools = dialog.selectedTools.sorted().toMutableList()
        refreshToolSummaries(draft)
    }

    private fun resolveInitialBuiltInTools(configured: List<String>): Set<String> {
        if (configured.isEmpty()) {
            return ToolCatalog.parse(WorkspaceConfigurationState.getInstance(project).state.enabledTools)
        }
        val policy = AgentToolPolicy.of(configured)
        val allNames = ToolCatalog.entries.map { it.name }
        val defaults = ToolCatalog.parse(WorkspaceConfigurationState.getInstance(project).state.enabledTools)
        val base =
            when {
                policy.saysNothing -> defaults
                policy.allowed != null || policy.takesAll || policy.denied.isNotEmpty() ->
                    allNames.filterTo(mutableSetOf()) { policy.keeps(it) }
                else -> defaults
            }
        return (base + policy.additions).filterTo(mutableSetOf()) { it !in policy.denied }
    }

    private fun chooseMcpTools() {
        val draft = activeDraft ?: return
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
                        if (draft.mcpTools.isEmpty()) {
                            emptySet()
                        } else {
                            entries
                                .filter { AgentMcpSelection.includes(draft.mcpTools, it.serverName, it.qualifiedName) }
                                .mapTo(mutableSetOf()) { it.qualifiedName }
                        }
                    val dialog = McpToolSelectionDialog(project, entries, preselected)
                    if (!dialog.showAndGet()) return
                    draft.overrideMcpTools = true
                    draft.mcpTools = dialog.selectedTools.sorted().toMutableList()
                    overrideMcpBox.isSelected = true
                    refreshToolSummaries(draft)
                }
            }
        ProgressManager.getInstance().run(task)
    }

    private fun addAgent() {
        commitCurrent()
        val draft = Draft(name = "new-agent-${listModel.size() + 1}")
        listModel.addElement(draft)
        agentList.selectedIndex = listModel.size() - 1
    }

    private fun duplicateAgent() {
        commitCurrent()
        val selected = agentList.selectedValue ?: return
        val copy =
            Draft(
                name = "${selected.name}-copy",
                description = selected.description,
                prompt = selected.prompt,
                tools = selected.tools.toMutableList(),
                overrideMcpTools = selected.overrideMcpTools,
                mcpTools = selected.mcpTools.toMutableList(),
                skills = selected.skills.toMutableList(),
                configurationName = selected.configurationName,
                model = selected.model,
            )
        listModel.addElement(copy)
        agentList.selectedIndex = listModel.size() - 1
    }

    private fun removeAgent() {
        val index = agentList.selectedIndex
        if (index < 0) return
        activeDraft = null
        listModel.removeElementAt(index)
        if (listModel.size() > 0) {
            agentList.selectedIndex = index.coerceAtMost(listModel.size() - 1)
        } else {
            loadDraft(null)
        }
    }

    private fun commitCurrent() {
        if (updating) return
        val draft = activeDraft ?: return
        draft.name = nameField.text
        draft.description = descriptionField.text
        val selectedProvider = providerCombo.selectedItem as? String
        draft.configurationName = if (selectedProvider == ACTIVE_PROVIDER_OPTION) "" else selectedProvider.orEmpty()
        draft.model = modelField.text
        draft.overrideMcpTools = overrideMcpBox.isSelected
        draft.prompt = promptArea.text
        agentList.repaint()
    }

    private fun loadDraft(draft: Draft?) {
        updating = true
        try {
            activeDraft = draft
            val enabled = draft != null
            nameField.isEnabled = enabled
            descriptionField.isEnabled = enabled
            providerCombo.isEnabled = enabled
            modelField.isEnabled = enabled
            chooseToolsButton.isEnabled = enabled
            inheritToolsButton.isEnabled = enabled
            overrideMcpBox.isEnabled = enabled
            chooseSkillsButton.isEnabled = enabled
            clearSkillsButton.isEnabled = enabled
            promptArea.isEnabled = enabled
            if (draft == null) {
                nameField.text = ""
                descriptionField.text = ""
                providerCombo.selectedItem = ACTIVE_PROVIDER_OPTION
                modelField.text = ""
                toolsSummaryLabel.text = ""
                overrideMcpBox.isSelected = false
                mcpToolsSummaryLabel.text = ""
                chooseMcpToolsButton.isEnabled = false
                clearMcpToolsButton.isEnabled = false
                skillsSummaryLabel.text = ""
                promptArea.text = ""
                return
            }
            nameField.text = draft.name
            descriptionField.text = draft.description
            val providerItem = draft.configurationName.ifBlank { ACTIVE_PROVIDER_OPTION }
            ensureComboContains(providerItem)
            providerCombo.selectedItem = providerItem
            modelField.text = draft.model
            overrideMcpBox.isSelected = draft.overrideMcpTools
            refreshToolSummaries(draft)
            promptArea.text = draft.prompt
        } finally {
            updating = false
        }
    }

    private fun refreshToolSummaries(draft: Draft) {
        toolsSummaryLabel.text =
            if (draft.tools.isEmpty()) {
                "Inherits workspace defaults"
            } else {
                val preview = draft.tools.take(3).joinToString(", ")
                val suffix = if (draft.tools.size > 3) " +${draft.tools.size - 3} more" else ""
                "${draft.tools.size} selected ($preview$suffix)"
            }
        toolsSummaryLabel.toolTipText = draft.tools.joinToString(", ").ifBlank { "Inherits workspace default tools" }
        inheritToolsButton.isEnabled = draft.tools.isNotEmpty()

        val mcpEnabled = draft.overrideMcpTools
        chooseMcpToolsButton.isEnabled = mcpEnabled
        clearMcpToolsButton.isEnabled = mcpEnabled
        mcpToolsSummaryLabel.text =
            when {
                !mcpEnabled -> "Inherits workspace MCP defaults"
                draft.mcpTools.isEmpty() -> "None (no MCP tools)"
                else -> {
                    val preview = draft.mcpTools.take(3).joinToString(", ")
                    val suffix = if (draft.mcpTools.size > 3) " +${draft.mcpTools.size - 3} more" else ""
                    "${draft.mcpTools.size} selected ($preview$suffix)"
                }
            }
        mcpToolsSummaryLabel.toolTipText =
            if (!mcpEnabled) "Inherits workspace MCP defaults" else draft.mcpTools.joinToString(", ").ifBlank { "None" }

        skillsSummaryLabel.text =
            if (draft.skills.isEmpty()) {
                "None"
            } else {
                val preview = draft.skills.take(3).joinToString(", ")
                val suffix = if (draft.skills.size > 3) " +${draft.skills.size - 3} more" else ""
                "${draft.skills.size} selected ($preview$suffix)"
            }
        skillsSummaryLabel.toolTipText = draft.skills.joinToString(", ").ifBlank { "No skills pre-enabled" }
        clearSkillsButton.isEnabled = draft.skills.isNotEmpty()
    }

    private fun refillProviderCombo() {
        val items = listOf(ACTIVE_PROVIDER_OPTION) + providerNames
        providerCombo.model = DefaultComboBoxModel(items.toTypedArray())
    }

    private fun ensureComboContains(item: String) {
        val model = providerCombo.model as DefaultComboBoxModel<String>
        for (i in 0 until model.size) {
            if (model.getElementAt(i) == item) return
        }
        model.addElement(item)
    }

    private fun cleanList(items: List<String>): MutableList<String> =
        items
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toMutableList()

    private fun parseProviderNames(text: String): List<String> =
        runCatching { AgentConfiguration.parseAll(text).map { it.name } }.getOrDefault(emptyList())

    private companion object {
        const val ACTIVE_PROVIDER_OPTION = "(Active chat provider)"
    }
}
