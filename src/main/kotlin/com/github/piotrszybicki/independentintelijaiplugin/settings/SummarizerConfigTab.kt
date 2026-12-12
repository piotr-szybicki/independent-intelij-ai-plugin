package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent

internal class SummarizerConfigTab(
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
) : WorkspaceConfigTab {
    override val title: String = "Summarizer"

    private var providerNames: List<String> = parseProviderNames(initialJsonText)
    private val providerCombo = ComboBox<String>()
    private val modelField = JBTextField(initialState.summarizer.model, 28)
    private val maxTokensField = JBTextField(initialState.summarizer.maxTokens.toString(), 12)
    private val minInputTokensField = JBTextField(initialState.summarizer.minInputTokens.toString(), 12)
    private val thinkingCombo = ComboBox(DefaultComboBoxModel(ThinkingMode.entries.toTypedArray()))
    private val promptArea = JBTextArea(initialState.summarizer.prompt, 8, 44).apply { lineWrap = true }

    override val component: JComponent = buildUi()

    init {
        refillProviderCombo(initialState.summarizer.configurationName)
        thinkingCombo.selectedItem =
            ThinkingMode.parse(initialState.summarizer.thinking) ?: SummarizerConfig.DEFAULT_THINKING
    }

    override fun validate(): ValidationInfo? {
        val maxTokens = maxTokensField.text.trim().toIntOrNull()
        if (maxTokens == null || maxTokens < 1) {
            return ValidationInfo("Summarizer max tokens must be at least 1.", maxTokensField)
        }
        val minInput = minInputTokensField.text.trim().toIntOrNull()
        if (minInput == null || minInput < 0) {
            return ValidationInfo("Summarizer min input tokens must be 0 or greater.", minInputTokensField)
        }
        return null
    }

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        val selectedProvider = providerCombo.selectedItem as? String
        val configurationName = if (selectedProvider == ACTIVE_PROVIDER_OPTION) "" else selectedProvider.orEmpty()
        val thinking = (thinkingCombo.selectedItem as? ThinkingMode) ?: SummarizerConfig.DEFAULT_THINKING
        state.summarizer =
            WorkspaceConfigurationState.SummarizerState(
                configurationName = configurationName.trim(),
                model = modelField.text.trim(),
                maxTokens = maxTokensField.text.trim().toInt(),
                minInputTokens = minInputTokensField.text.trim().toInt(),
                thinking = thinking.fileName,
                prompt = promptArea.text.trim(),
            )
    }

    override fun reloadFromJson(jsonText: String) {
        val current = (providerCombo.selectedItem as? String).orEmpty()
        providerNames = parseProviderNames(jsonText)
        refillProviderCombo(if (current == ACTIVE_PROVIDER_OPTION) "" else current)
    }

    private fun buildUi(): JComponent {
        val content =
            panel {
                row("Provider:") { cell(providerCombo).align(AlignX.FILL) }
                row("Model override:") {
                    cell(modelField).align(AlignX.FILL)
                }.rowComment("Leave blank to use the selected provider's default model.")
                row("Max output tokens:") { cell(maxTokensField) }
                row("Min input tokens:") {
                    cell(minInputTokensField)
                }.rowComment("Inputs shorter than this are not summarized.")
                row("Thinking mode:") { cell(thinkingCombo).align(AlignX.FILL) }
                row("Custom prompt:") {
                    scrollCell(promptArea).align(AlignX.FILL)
                }.rowComment("Leave blank to use the built-in summarizer prompt.")
            }.apply { border = JBUI.Borders.empty(8, 12) }

        return JBScrollPane(content).apply { border = JBUI.Borders.empty() }
    }

    private fun refillProviderCombo(selectedName: String) {
        val items = mutableListOf(ACTIVE_PROVIDER_OPTION)
        items.addAll(providerNames)
        if (selectedName.isNotBlank() && selectedName !in items) {
            items.add(selectedName)
        }
        providerCombo.model = DefaultComboBoxModel(items.toTypedArray())
        providerCombo.selectedItem = selectedName.ifBlank { ACTIVE_PROVIDER_OPTION }
    }

    private fun parseProviderNames(text: String): List<String> =
        runCatching { AgentConfiguration.parseAll(text).map { it.name } }.getOrDefault(emptyList())

    private companion object {
        const val ACTIVE_PROVIDER_OPTION = "(Active chat provider)"
    }
}
