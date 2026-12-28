package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCategory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

class ToolSelectionDialog(
    project: Project?,
    selected: Set<String>,
    includeDelegate: Boolean = false,
) : DialogWrapper(project) {
    private val entries =
        ToolCatalog.entries +
            if (includeDelegate) {
                listOf(ToolCatalog.Entry("delegate_to_agent", ToolCategory.SUPPORT) { error("UI only") })
            } else {
                emptyList()
            }

    private val boxes: Map<String, JBCheckBox> =
        entries.associate { it.name to JBCheckBox(it.name, it.name in selected) }

    private val masters: Map<ToolCategory, JBCheckBox> =
        ToolCategory.entries.associateWith { JBCheckBox(it.displayName) }

    private val summary = JBLabel()

    val selectedTools: Set<String>
        get() = boxes.filterValues { it.isSelected }.keys

    init {
        title = "Select Tools"
        setOKButtonText("Use These Tools")
        wireListeners()
        init()
        syncMasters()
        refreshSummary()
    }

    override fun createCenterPanel(): JComponent {
        val content =
            panel {
                row {
                    comment(
                        "Every selected tool's definition is sent with every message, so the set is a " +
                            "standing cost on each turn whether the model uses any of it or not. A " +
                            "tool that is not selected cannot be called at all, so this bounds what " +
                            "the assistant may do as well as what it costs.",
                    )
                }
                row {
                    button("Select All") { select(entries.mapTo(mutableSetOf()) { it.name }) }
                    button("Clear") { select(emptySet()) }
                }
                for (category in ToolCategory.entries) {
                    group {
                        row { cell(masters.getValue(category)) }
                        indent {
                            for (entry in entries.filter { it.category == category }) {
                                row { cell(boxes.getValue(entry.name)) }
                            }
                        }
                    }
                }
            }

        return JPanel(BorderLayout()).apply {
            add(JBScrollPane(content).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
            add(summary.apply { border = JBUI.Borders.emptyTop(8) }, BorderLayout.SOUTH)
            preferredSize = JBUI.size(460, 560)
        }
    }

    private fun wireListeners() {
        masters.forEach { (category, master) ->
            master.addActionListener {
                boxesIn(category).forEach { it.isSelected = master.isSelected }
                refreshSummary()
            }
        }
        boxes.values.forEach { box ->
            box.addActionListener {
                syncMasters()
                refreshSummary()
            }
        }
    }

    private fun select(names: Set<String>) {
        boxes.forEach { (name, box) -> box.isSelected = name in names }
        syncMasters()
        refreshSummary()
    }

    private fun boxesIn(category: ToolCategory): List<JBCheckBox> =
        ToolCatalog.entries.filter { it.category == category }.map { boxes.getValue(it.name) }

    private fun syncMasters() =
        masters.forEach { (category, master) -> master.isSelected = boxesIn(category).all { it.isSelected } }

    private fun refreshSummary() {
        summary.text = "${selectedTools.size} of ${boxes.size} tools selected"
    }
}
