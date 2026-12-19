package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListSelectionModel

internal class SubAgentDraftList(
    initialEntries: List<WorkspaceConfigurationState.AgentRosterEntryState>,
) {
    class Draft(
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

    private val listModel = DefaultListModel<Draft>()

    val component: JBList<Draft> =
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
                    }
                }
        }

    init {
        initialEntries.forEach { entry ->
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
    }

    fun selectFirstIfPresent(): Draft? {
        if (listModel.size() > 0) {
            component.selectedIndex = 0
            return component.selectedValue
        }
        return null
    }

    fun add() {
        val draft = Draft(name = "new-agent-${listModel.size() + 1}")
        listModel.addElement(draft)
        component.selectedIndex = listModel.size() - 1
    }

    fun duplicate() {
        val selected = component.selectedValue ?: return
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
        component.selectedIndex = listModel.size() - 1
    }

    fun removeSelected(): Boolean {
        val index = component.selectedIndex
        if (index < 0) return false
        listModel.removeElementAt(index)
        return if (listModel.size() > 0) {
            component.selectedIndex = index.coerceAtMost(listModel.size() - 1)
            true
        } else {
            false
        }
    }

    fun validate(nameField: JComponent): ValidationInfo? {
        val seen = mutableSetOf<String>()
        for (index in 0 until listModel.size()) {
            val trimmed = listModel.getElementAt(index).name.trim()
            if (trimmed.isEmpty()) {
                component.selectedIndex = index
                return ValidationInfo("Each sub-agent must have a name.", nameField)
            }
            if (!seen.add(trimmed)) {
                component.selectedIndex = index
                return ValidationInfo("Duplicate sub-agent name \"$trimmed\".", nameField)
            }
        }
        return null
    }

    fun toRosterState(): MutableList<WorkspaceConfigurationState.AgentRosterEntryState> =
        buildList {
            for (index in 0 until listModel.size()) {
                val draft = listModel.getElementAt(index)
                add(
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
        }.toMutableList()

    private fun cleanList(items: List<String>): MutableList<String> =
        items
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toMutableList()
}
