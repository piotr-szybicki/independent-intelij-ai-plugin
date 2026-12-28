package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillCatalog
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillDefinition
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillRoot
import com.github.piotrszybicki.independentintelijaiplugin.tools.ToolCatalog
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.io.File
import javax.swing.JComponent

internal class DefaultsConfigTab(
    private val project: Project,
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "Defaults & Tools"

    private val maxIterationsField = JBTextField(initialState.maxIterations.toString(), 10)
    private val maxOutputTokensField =
        JBTextField(initialState.conversationDefaults.maxToolOutputTokens.toString(), 10)
    private val checkOutputTokensBox =
        JBCheckBox(
            "Highlight tool calls with a red border when output exceeds token limit",
            initialState.conversationDefaults.checkToolOutputTokens,
        )

    private var enabledBuiltInTools: Set<String> = ToolCatalog.parse(initialState.enabledTools)
    private val enabledToolsSummary = JBLabel()

    private val overrideConversationToolsBox =
        JBCheckBox(
            "Override default tools for new conversations",
            initialState.conversationDefaults.overrideTools,
        )
    private var conversationDefaultTools: Set<String> = initialState.conversationDefaults.tools.toSet()
    private val conversationToolsSummary = JBLabel()

    private val overrideConversationMcpBox =
        JBCheckBox(
            "Override default MCP tools for new conversations (CSV)",
            initialState.conversationDefaults.overrideMcpTools,
        )
    private val conversationMcpField =
        JBTextField(initialState.conversationDefaults.mcpTools.joinToString(", "), 32)

    private val skillPathsArea =
        JBTextArea(initialState.skillPaths, 4, 40).apply { lineWrap = false }
    private var enabledSkills: Set<String> =
        initialState.enabledSkills
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
    private val enabledSkillsSummary = JBLabel()
    private var defaultChatSkills: Set<String> = initialState.conversationDefaults.skills.toSet()
    private val defaultChatSkillsSummary = JBLabel()

    override val component: JComponent = buildUi()

    init {
        refreshSummaries()
        overrideConversationToolsBox.addActionListener { refreshSummaries() }
        overrideConversationMcpBox.addActionListener {
            conversationMcpField.isEnabled = overrideConversationMcpBox.isSelected
        }
        conversationMcpField.isEnabled = overrideConversationMcpBox.isSelected
    }

    override fun validate(): ValidationInfo? {
        val maxIter = maxIterationsField.text.trim().toIntOrNull()
        if (maxIter == null || maxIter < 1) {
            return ValidationInfo("Max iterations must be at least 1.", maxIterationsField)
        }
        val maxOut = maxOutputTokensField.text.trim().toIntOrNull()
        if (maxOut == null || maxOut < 0) {
            return ValidationInfo("Max tool output tokens must be 0 or greater.", maxOutputTokensField)
        }
        return null
    }

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        state.maxIterations = maxIterationsField.text.trim().toInt()
        state.enabledTools = ToolCatalog.format(enabledBuiltInTools)
        state.skillPaths = skillPathsArea.text.trim()
        state.enabledSkills = enabledSkills.sorted().joinToString(",")
        state.conversationDefaults =
            WorkspaceConfigurationState.ConversationDefaultsState(
                overrideTools = overrideConversationToolsBox.isSelected,
                tools = conversationDefaultTools.sorted().toMutableList(),
                overrideMcpTools = overrideConversationMcpBox.isSelected,
                mcpTools = splitCsv(conversationMcpField.text),
                skills = defaultChatSkills.sorted().toMutableList(),
                maxToolOutputTokens = maxOutputTokensField.text.trim().toInt(),
                checkToolOutputTokens = checkOutputTokensBox.isSelected,
            )
    }

    private fun buildUi(): JComponent {
        val content =
            panel {
                group("Turn and Output Limits") {
                    row("Max iterations per turn:") { cell(maxIterationsField) }
                    row("Max tool output tokens:") { cell(maxOutputTokensField) }
                    row { cell(checkOutputTokensBox) }
                }
                group("Built-in and MCP Tool Defaults") {
                    row("Enabled built-in tools:") {
                        cell(enabledToolsSummary)
                        button("Choose Tools…") { chooseEnabledTools() }
                    }
                    row { cell(overrideConversationToolsBox) }
                    indent {
                        row("Conversation tools:") {
                            cell(conversationToolsSummary)
                            button("Choose Conversation Tools…") { chooseConversationTools() }
                        }
                    }
                    row { cell(overrideConversationMcpBox) }
                    indent {
                        row("MCP tool names:") { cell(conversationMcpField).align(AlignX.FILL) }
                    }
                }
                group("Skills") {
                    row("Skill search paths:") {
                        scrollCell(skillPathsArea).align(AlignX.FILL)
                    }.rowComment("One path per line (relative to project root or absolute). .skills is always scanned.")
                    row("Allowed skills:") {
                        cell(enabledSkillsSummary)
                        button("Choose Skills…") { chooseEnabledSkills() }
                    }
                    row("Default chat skills:") {
                        cell(defaultChatSkillsSummary)
                        button("Choose Default Skills…") { chooseDefaultChatSkills() }
                        button("None") {
                            defaultChatSkills = emptySet()
                            refreshSummaries()
                        }
                    }.rowComment("Skills switched on automatically when a new chat starts.")
                }
            }.apply { border = JBUI.Borders.empty(8, 12) }

        return JBScrollPane(content).apply { border = JBUI.Borders.empty() }
    }

    private fun chooseEnabledTools() {
        val dialog = ToolSelectionDialog(project, enabledBuiltInTools)
        if (!dialog.showAndGet()) return
        enabledBuiltInTools = dialog.selectedTools
        refreshSummaries()
    }

    private fun chooseConversationTools() {
        val initial =
            if (conversationDefaultTools.isEmpty() && !overrideConversationToolsBox.isSelected) {
                enabledBuiltInTools
            } else {
                conversationDefaultTools
            }
        val dialog = ToolSelectionDialog(project, initial, includeDelegate = true)
        if (!dialog.showAndGet()) return
        overrideConversationToolsBox.isSelected = true
        conversationDefaultTools = dialog.selectedTools
        refreshSummaries()
    }

    private fun chooseEnabledSkills() {
        val discovered = discoverSkills() ?: return
        val dialog = SkillSelectionDialog(project, discovered, enabledSkills)
        if (!dialog.showAndGet()) return
        val chosen = dialog.selectedSkills
        enabledSkills = if (chosen.size == discovered.size) emptySet() else chosen
        refreshSummaries()
    }

    private fun chooseDefaultChatSkills() {
        val discovered = discoverSkills() ?: return
        val dialog = SkillSelectionDialog(project, discovered, defaultChatSkills, emptyMeansAll = false)
        if (!dialog.showAndGet()) return
        defaultChatSkills = dialog.selectedSkills
        refreshSummaries()
    }

    private fun discoverSkills(): List<SkillDefinition>? {
        val base = project.basePath?.let(::File)
        val roots =
            (SkillRoot.parseAll(".skills", base) + SkillRoot.parseAll(skillPathsArea.text, base))
                .distinctBy { it.directory?.path ?: it.configured }
        val discovered = SkillCatalog.scan(roots).skills
        if (discovered.isEmpty()) {
            Messages.showInfoMessage(
                project,
                "No skills were found in the configured skill paths.",
                "Select Skills",
            )
            return null
        }
        return discovered
    }

    private fun refreshSummaries() {
        enabledToolsSummary.text = "${enabledBuiltInTools.size} of ${ToolCatalog.entries.size} selected"
        conversationToolsSummary.text =
            if (overrideConversationToolsBox.isSelected) {
                "${conversationDefaultTools.size} selected for new chats"
            } else {
                "Inherits enabled built-in tools"
            }
        enabledSkillsSummary.text =
            if (enabledSkills.isEmpty()) "All discovered skills" else "${enabledSkills.size} selected"
        defaultChatSkillsSummary.text =
            if (defaultChatSkills.isEmpty()) {
                "None"
            } else {
                val sorted = defaultChatSkills.sorted()
                val preview = sorted.take(3).joinToString(", ")
                val suffix = if (sorted.size > 3) " +${sorted.size - 3} more" else ""
                "${sorted.size} selected ($preview$suffix)"
            }
        defaultChatSkillsSummary.toolTipText =
            defaultChatSkills.sorted().joinToString(", ").ifBlank { "No skills enabled by default" }
    }

    private fun splitCsv(text: String): MutableList<String> =
        text
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toMutableList()
}
