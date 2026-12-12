package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.ScrollPaneConstants

internal class SystemPromptConfigTab(
    private val project: Project,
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
            emptyText.text =
                "Leave blank to fall back to ${ProjectSystemPrompt.FILE_NAME} in the project root, " +
                "or write your workspace system prompt here…"
        }

    override val component: JComponent = buildUi()

    override fun validate(): ValidationInfo? = null

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        state.systemPrompt = promptArea.text.trim()
    }

    private fun buildUi(): JComponent =
        panel {
            row {
                button("Load from ${ProjectSystemPrompt.FILE_NAME}") { loadFromAgentMd() }
                button("Clear (Use ${ProjectSystemPrompt.FILE_NAME})") { promptArea.text = "" }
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
                    "Used as the main assistant system prompt for this workspace. Supports " +
                        "\${env:VAR} and \${sys:property.name} placeholders. If left blank, " +
                        "${ProjectSystemPrompt.FILE_NAME} in the project root is used.",
                )
        }.apply { border = JBUI.Borders.empty(8, 12) }

    private fun loadFromAgentMd() {
        val root = project.basePath?.let { Path.of(it) }
        val file = root?.resolve(ProjectSystemPrompt.FILE_NAME)
        if (file == null || !Files.isRegularFile(file)) {
            Messages.showInfoMessage(
                project,
                "No ${ProjectSystemPrompt.FILE_NAME} file was found in the project root.",
                "Load System Prompt",
            )
            return
        }
        val text =
            runCatching { Files.readString(file) }.getOrElse { error ->
                Messages.showErrorDialog(
                    project,
                    "Could not read $file: ${error.message}",
                    "Load System Prompt",
                )
                return
            }
        promptArea.text = text.trimEnd()
        promptArea.caretPosition = 0
    }
}
