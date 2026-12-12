package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel

internal class ProvidersConfigTab(
    initialJsonText: String,
    initialState: WorkspaceConfigurationState.State,
    private val onReloadJson: () -> Unit,
) : WorkspaceConfigTab {
    override val title: String = "Providers"

    private class Draft(
        var thinking: ThinkingMode,
        var effort: Effort,
        var maxTokens: String,
        var contextWindow: String,
        var timeoutSeconds: String,
    )

    private var jsonProviders: List<AgentConfiguration> = parseProviders(initialJsonText)
    private val drafts: MutableMap<String, Draft> = mutableMapOf()
    private val listModel = DefaultListModel<AgentConfiguration>()
    private val providerList =
        JBList(listModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer =
                object : ColoredListCellRenderer<AgentConfiguration>() {
                    override fun customizeCellRenderer(
                        list: JList<out AgentConfiguration>,
                        value: AgentConfiguration,
                        index: Int,
                        selected: Boolean,
                        hasFocus: Boolean,
                    ) {
                        append(value.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                        append("  ${value.protocol.wireName}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                    }
                }
        }

    private var activeSelection: String? = null
    private var updatingFields = false

    private val urlLabel = JBLabel()
    private val protocolLabel = JBLabel()
    private val authLabel = JBLabel()
    private val modelsLabel = JBLabel()
    private val thinkingCombo = ComboBox(DefaultComboBoxModel(ThinkingMode.entries.toTypedArray()))
    private val effortCombo = ComboBox(DefaultComboBoxModel(Effort.entries.toTypedArray()))
    private val maxTokensField = JBTextField(12)
    private val contextWindowField = JBTextField(12)
    private val timeoutField = JBTextField(12)

    override val component: JComponent = buildUi()

    init {
        seedDrafts(initialState)
        refillList()
        wireSelection()
        if (listModel.size() > 0) {
            providerList.selectedIndex = 0
        }
    }

    override fun validate(): ValidationInfo? {
        commitCurrentSelection()
        for ((name, draft) in drafts) {
            val max = draft.maxTokens.trim().toIntOrNull()
            if (max == null || max < 1) {
                return ValidationInfo("Provider \"$name\": max tokens must be at least 1.", maxTokensField)
            }
            val ctx = draft.contextWindow.trim().toIntOrNull()
            if (ctx == null || ctx < 0) {
                return ValidationInfo("Provider \"$name\": context window must be 0 or greater.", contextWindowField)
            }
            val timeout = draft.timeoutSeconds.trim().toIntOrNull()
            if (timeout == null || timeout < 1) {
                return ValidationInfo("Provider \"$name\": timeout must be at least 1 second.", timeoutField)
            }
        }
        return null
    }

    override fun applyTo(state: WorkspaceConfigurationState.State) {
        commitCurrentSelection()
        val byName = jsonProviders.associateBy { it.name }
        state.providerPreferences =
            drafts.entries
                .mapNotNull { (name, draft) ->
                    val base = byName[name]
                    val maxTokens = draft.maxTokens.trim().toIntOrNull() ?: return@mapNotNull null
                    val ctx = draft.contextWindow.trim().toIntOrNull() ?: return@mapNotNull null
                    val timeout = draft.timeoutSeconds.trim().toIntOrNull() ?: return@mapNotNull null
                    if (base != null && matchesBase(draft, base, maxTokens, ctx, timeout)) {
                        return@mapNotNull null
                    }
                    WorkspaceConfigurationState.ProviderPreferenceState(
                        providerName = name,
                        thinking = draft.thinking.fileName,
                        effort = draft.effort.fileName,
                        maxTokens = maxTokens,
                        contextWindowTokens = ctx,
                        requestTimeoutSeconds = timeout,
                    )
                }.toMutableList()
    }

    override fun reloadFromJson(jsonText: String) {
        commitCurrentSelection()
        val previouslySelected = activeSelection
        jsonProviders = parseProviders(jsonText)
        for (provider in jsonProviders) {
            drafts.putIfAbsent(provider.name, defaultDraft(provider))
        }
        refillList()
        val targetIndex = jsonProviders.indexOfFirst { it.name == previouslySelected }.takeIf { it >= 0 } ?: 0
        if (listModel.size() > 0) {
            providerList.selectedIndex = targetIndex
            loadSelection(providerList.selectedValue)
        } else {
            loadSelection(null)
        }
    }

    private fun buildUi(): JComponent {
        val left =
            JPanel(BorderLayout()).apply {
                border = JBUI.Borders.empty(4)
                add(JBScrollPane(providerList), BorderLayout.CENTER)
            }
        val right =
            panel {
                group("Connection and Auth (from JSON)") {
                    row("Endpoint URL:") { cell(urlLabel).align(AlignX.FILL) }
                    row("Protocol:") { cell(protocolLabel) }
                    row("Auth and Token:") { cell(authLabel).align(AlignX.FILL) }
                    row("Models:") { cell(modelsLabel).align(AlignX.FILL) }
                    row {
                        button("Reload Auth JSON") { onReloadJson() }
                    }
                }
                group("Workspace Runtime Preferences") {
                    row("Thinking mode:") { cell(thinkingCombo).align(AlignX.FILL) }
                    row("Effort:") { cell(effortCombo).align(AlignX.FILL) }
                    row("Max output tokens:") { cell(maxTokensField) }
                    row("Context window tokens:") { cell(contextWindowField) }
                    row("Request timeout (seconds):") { cell(timeoutField) }
                    row {
                        button("Reset to JSON Defaults") { resetSelectedToJson() }
                    }
                }
            }.apply { border = JBUI.Borders.empty(4, 12) }

        return JBSplitter(false, 0.32f).apply {
            firstComponent = left
            secondComponent = JBScrollPane(right).apply { border = JBUI.Borders.empty() }
        }
    }

    private fun seedDrafts(state: WorkspaceConfigurationState.State) {
        val prefs = state.providerPreferences.associateBy { it.providerName }
        for (provider in jsonProviders) {
            val pref = prefs[provider.name]
            drafts[provider.name] =
                Draft(
                    thinking =
                        pref?.thinking?.takeIf { it.isNotBlank() }?.let(ThinkingMode::parse) ?: provider.thinking,
                    effort = pref?.effort?.takeIf { it.isNotBlank() }?.let(Effort::parse) ?: provider.effort,
                    maxTokens = (pref?.maxTokens?.takeIf { it >= 1 } ?: provider.maxTokens).toString(),
                    contextWindow =
                        (pref?.contextWindowTokens?.takeIf { it >= 0 } ?: provider.contextWindowTokens).toString(),
                    timeoutSeconds =
                        (pref?.requestTimeoutSeconds?.takeIf { it >= 1 } ?: provider.requestTimeoutSeconds).toString(),
                )
        }
    }

    private fun refillList() {
        listModel.clear()
        jsonProviders.forEach { listModel.addElement(it) }
    }

    private fun wireSelection() {
        providerList.addListSelectionListener { event ->
            if (event.valueIsAdjusting) return@addListSelectionListener
            commitCurrentSelection()
            loadSelection(providerList.selectedValue)
        }
    }

    private fun commitCurrentSelection() {
        if (updatingFields) return
        val name = activeSelection ?: return
        val draft = drafts[name] ?: return
        draft.thinking = (thinkingCombo.selectedItem as? ThinkingMode) ?: draft.thinking
        draft.effort = (effortCombo.selectedItem as? Effort) ?: draft.effort
        draft.maxTokens = maxTokensField.text
        draft.contextWindow = contextWindowField.text
        draft.timeoutSeconds = timeoutField.text
    }

    private fun loadSelection(provider: AgentConfiguration?) {
        updatingFields = true
        try {
            activeSelection = provider?.name
            val enabled = provider != null
            thinkingCombo.isEnabled = enabled
            effortCombo.isEnabled = enabled
            maxTokensField.isEnabled = enabled
            contextWindowField.isEnabled = enabled
            timeoutField.isEnabled = enabled
            if (provider == null) {
                urlLabel.text = "No providers loaded from auth JSON."
                protocolLabel.text = ""
                authLabel.text = ""
                modelsLabel.text = ""
                maxTokensField.text = ""
                contextWindowField.text = ""
                timeoutField.text = ""
                return
            }
            val draft = drafts.getOrPut(provider.name) { defaultDraft(provider) }
            urlLabel.text = provider.url
            protocolLabel.text = provider.protocol.wireName
            authLabel.text = "${provider.authScheme.headerName} (${provider.tokenDescription})"
            modelsLabel.text = provider.models.joinToString(", ")
            thinkingCombo.selectedItem = draft.thinking
            effortCombo.selectedItem = draft.effort
            maxTokensField.text = draft.maxTokens
            contextWindowField.text = draft.contextWindow
            timeoutField.text = draft.timeoutSeconds
        } finally {
            updatingFields = false
        }
    }

    private fun resetSelectedToJson() {
        val provider = providerList.selectedValue ?: return
        drafts[provider.name] = defaultDraft(provider)
        loadSelection(provider)
    }

    private fun defaultDraft(provider: AgentConfiguration): Draft =
        Draft(
            thinking = provider.thinking,
            effort = provider.effort,
            maxTokens = provider.maxTokens.toString(),
            contextWindow = provider.contextWindowTokens.toString(),
            timeoutSeconds = provider.requestTimeoutSeconds.toString(),
        )

    private fun matchesBase(
        draft: Draft,
        base: AgentConfiguration,
        maxTokens: Int,
        ctx: Int,
        timeout: Int,
    ): Boolean {
        val reasoningMatches = draft.thinking == base.thinking && draft.effort == base.effort
        val limitsMatch =
            maxTokens == base.maxTokens &&
                ctx == base.contextWindowTokens &&
                timeout == base.requestTimeoutSeconds
        return reasoningMatches && limitsMatch
    }

    private fun parseProviders(text: String): List<AgentConfiguration> =
        runCatching { AgentConfiguration.parseAll(text) }.getOrDefault(emptyList())
}
