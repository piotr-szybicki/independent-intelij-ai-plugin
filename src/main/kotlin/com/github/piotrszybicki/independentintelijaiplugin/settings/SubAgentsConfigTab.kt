package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.JBColor
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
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
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

internal class SubAgentsConfigTab(
    private val project: Project,
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "Sub-Agents"

    private var providerNames: List<String> = parseProviderNames(initialJsonText)
    private val draftList = SubAgentDraftList(initialState.agents)
    private val agentList = draftList.component

    private var activeDraft: SubAgentDraftList.Draft? = null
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
        wireListeners()
        if (draftList.selectFirstIfPresent() == null) loadDraft(null)
    }

    override fun validate(): ValidationInfo? {
        commitCurrent()
        return draftList.validate(nameField)
    }

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        commitCurrent()
        state.agents = draftList.toRosterState()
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

        return JBSplitter(false, 0.24f).apply {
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
        SubAgentsToolPolicyPicker.chooseSkills(project, draft.skills) { selected ->
            draft.skills = selected
            refreshToolSummaries(draft)
        }
    }

    private fun chooseBuiltInTools() {
        val draft = activeDraft ?: return
        SubAgentsToolPolicyPicker.chooseBuiltInTools(project, draft.tools) { selected ->
            draft.tools = selected
            refreshToolSummaries(draft)
        }
    }

    private fun chooseMcpTools() {
        val draft = activeDraft ?: return
        SubAgentsToolPolicyPicker.chooseMcpTools(project, draft.mcpTools) { selected ->
            draft.overrideMcpTools = true
            draft.mcpTools = selected
            overrideMcpBox.isSelected = true
            refreshToolSummaries(draft)
        }
    }

    private fun addAgent() {
        commitCurrent()
        draftList.add()
    }

    private fun duplicateAgent() {
        commitCurrent()
        draftList.duplicate()
    }

    private fun removeAgent() {
        activeDraft = null
        if (!draftList.removeSelected()) loadDraft(null)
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

    private fun loadDraft(draft: SubAgentDraftList.Draft?) {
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

    private fun refreshToolSummaries(draft: SubAgentDraftList.Draft) {
        toolsSummaryLabel.text =
            SubAgentsToolPolicyPicker.summarizeSelection(draft.tools, "Inherits workspace defaults")
        toolsSummaryLabel.toolTipText = draft.tools.joinToString(", ").ifBlank { "Inherits workspace default tools" }
        inheritToolsButton.isEnabled = draft.tools.isNotEmpty()

        val mcpEnabled = draft.overrideMcpTools
        chooseMcpToolsButton.isEnabled = mcpEnabled
        clearMcpToolsButton.isEnabled = mcpEnabled
        mcpToolsSummaryLabel.text =
            if (!mcpEnabled) {
                "Inherits workspace MCP defaults"
            } else {
                SubAgentsToolPolicyPicker.summarizeSelection(draft.mcpTools, "None (no MCP tools)")
            }
        mcpToolsSummaryLabel.toolTipText =
            if (!mcpEnabled) "Inherits workspace MCP defaults" else draft.mcpTools.joinToString(", ").ifBlank { "None" }

        skillsSummaryLabel.text = SubAgentsToolPolicyPicker.summarizeSelection(draft.skills, "None")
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

    private fun parseProviderNames(text: String): List<String> =
        runCatching { AgentConfiguration.parseAll(text).map { it.name } }.getOrDefault(emptyList())

    private companion object {
        const val ACTIVE_PROVIDER_OPTION = "(Active chat provider)"
    }
}
