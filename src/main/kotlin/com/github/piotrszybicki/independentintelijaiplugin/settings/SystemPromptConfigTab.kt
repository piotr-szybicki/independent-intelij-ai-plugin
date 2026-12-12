package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import javax.swing.JComponent
import javax.swing.ScrollPaneConstants

internal class SystemPromptConfigTab(
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "System Prompt"

    private val promptArea =
        JBTextArea(18, 60).apply {
            text = initialState.systemPrompt
            lineWrap = true
            wrapStyleWord = true
            font = JBUI.Fonts.label()
            margin = JBUI.insets(8, 10)
            emptyText.text = ProjectSystemPrompt.DEFAULT_PROMPT
        }

    override val component: JComponent = buildUi()

    override fun validate(): ValidationInfo? = null

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        state.systemPrompt = promptArea.text.trim()
    }

    private fun buildUi(): JComponent =
        panel {
            row {
                button("Reset to Default") { promptArea.text = "" }
            }
            row {
                cell(
                    JBScrollPane(promptArea).apply {
                        border = JBUI.Borders.customLine(JBColor.border(), 1)
                        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
                        preferredSize = JBUI.size(0, 380)
                    },
                ).align(Align.FILL)
            }.resizableRow()
                .rowComment(
                    "Sent as the main assistant system prompt for this workspace. Supports " +
                        "\${env:VAR} and \${sys:property.name} placeholders. Leave blank to use the " +
                        "built-in default prompt.",
                )
        }.apply { border = JBUI.Borders.empty(8, 12) }
}
