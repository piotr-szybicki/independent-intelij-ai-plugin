package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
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

internal class SubAgentsConfigTab(
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "Sub-Agents"

    private class Draft(
        var name: String = "",
        var description: String = "",
        var prompt: String = "",
        var tools: String = "",
        var overrideMcpTools: Boolean = false,
        var mcpTools: String = "",
        var skills: String = "",
        var specTemplate: String = "",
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
    private val toolsField = JBTextField(32)
    private val overrideMcpBox = JBCheckBox("Override MCP tools")
    private val mcpToolsField = JBTextField(32)
    private val skillsField = JBTextField(32)
    private val specTemplateField = JBTextField(32)
    private val promptArea = JBTextArea(8, 36).apply { lineWrap = true }

    override val component: JComponent = buildUi()

    init {
        refillProviderCombo()
        initialState.agents.forEach { entry ->
            listModel.addElement(
                Draft(
                    name = entry.name,
                    description = entry.description,
                    prompt = entry.prompt,
                    tools = entry.tools.joinToString(", "),
                    overrideMcpTools = entry.overrideMcpTools,
                    mcpTools = entry.mcpTools.joinToString(", "),
                    skills = entry.skills.joinToString(", "),
                    specTemplate = entry.specTemplate,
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
                    tools = splitCsv(draft.tools),
                    overrideMcpTools = draft.overrideMcpTools,
                    mcpTools = splitCsv(draft.mcpTools),
                    skills = splitCsv(draft.skills),
                    specTemplate = draft.specTemplate.trim(),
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
                row("Tools (CSV):") {
                    cell(toolsField).align(AlignX.FILL)
                }.rowComment("Comma-separated built-in tool names; leave blank to inherit.")
                row { cell(overrideMcpBox) }
                row("MCP tools (CSV):") {
                    cell(mcpToolsField).align(AlignX.FILL)
                }.rowComment("Selectors like github/*, *, or qualified tool names.")
                row("Skills (CSV):") { cell(skillsField).align(AlignX.FILL) }
                row("Spec template:") { cell(specTemplateField).align(AlignX.FILL) }
                row("System prompt:") { scrollCell(promptArea).align(AlignX.FILL) }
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
        overrideMcpBox.addActionListener {
            mcpToolsField.isEnabled = overrideMcpBox.isSelected && activeDraft != null
        }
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
                tools = selected.tools,
                overrideMcpTools = selected.overrideMcpTools,
                mcpTools = selected.mcpTools,
                skills = selected.skills,
                specTemplate = selected.specTemplate,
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
        draft.tools = toolsField.text
        draft.overrideMcpTools = overrideMcpBox.isSelected
        draft.mcpTools = mcpToolsField.text
        draft.skills = skillsField.text
        draft.specTemplate = specTemplateField.text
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
            toolsField.isEnabled = enabled
            overrideMcpBox.isEnabled = enabled
            skillsField.isEnabled = enabled
            specTemplateField.isEnabled = enabled
            promptArea.isEnabled = enabled
            if (draft == null) {
                nameField.text = ""
                descriptionField.text = ""
                providerCombo.selectedItem = ACTIVE_PROVIDER_OPTION
                modelField.text = ""
                toolsField.text = ""
                overrideMcpBox.isSelected = false
                mcpToolsField.text = ""
                mcpToolsField.isEnabled = false
                skillsField.text = ""
                specTemplateField.text = ""
                promptArea.text = ""
                return
            }
            nameField.text = draft.name
            descriptionField.text = draft.description
            val providerItem = draft.configurationName.ifBlank { ACTIVE_PROVIDER_OPTION }
            ensureComboContains(providerItem)
            providerCombo.selectedItem = providerItem
            modelField.text = draft.model
            toolsField.text = draft.tools
            overrideMcpBox.isSelected = draft.overrideMcpTools
            mcpToolsField.text = draft.mcpTools
            mcpToolsField.isEnabled = draft.overrideMcpTools
            skillsField.text = draft.skills
            specTemplateField.text = draft.specTemplate
            promptArea.text = draft.prompt
        } finally {
            updating = false
        }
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

    private fun splitCsv(text: String): MutableList<String> =
        text
            .split(',')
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
