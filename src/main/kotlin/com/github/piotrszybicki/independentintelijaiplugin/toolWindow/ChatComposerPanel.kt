package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.changes.ChangeSessionService
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillDefinition
import com.github.piotrszybicki.independentintelijaiplugin.tools.WebFetch
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.InplaceButton
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

internal class ChatComposerPanel(
    private val project: Project,
    changeSession: ChangeSessionService,
    private val currentChatId: () -> String,
    private val currentPromptHistory: () -> PromptHistory,
    activeSkills: () -> Set<String>,
    private val onSend: () -> Unit,
    onSessionOption: (SessionOption) -> Unit,
    onSkillAdded: (SkillDefinition) -> Unit,
    onSkillRemoved: (SkillDefinition) -> Unit,
    onOpenAgentFile: (Path) -> Unit,
) {
    val footer = ChatStatusFooter()

    private val input =
        ChatInputPane("Ask AI about this project…").apply {
            name = "chat.promptInput"
        }

    private val sendButton =
        JButton("Send").apply {
            name = "chat.sendButton"
            toolTipText = "Send message (Enter; Shift+Enter for a new line; Up/Down for prompt history)"
        }

    val attachments =
        ChatAttachments(project, { footer.statusText = it }, ::revalidateComposer).also {
            it.component.name = "chat.attachmentsBar"
        }

    private val attachButton =
        InplaceButton(
            "Attach the editor selection, or the whole file when nothing is selected " +
                "(press again with another file open to attach several)",
            AllIcons.Actions.AddFile,
        ) { attachments.attachFromEditor() }.apply { name = "chat.attachButton" }

    private val webFetchButton =
        JButton("Attach web page").apply {
            name = "chat.webFetchButton"
            toolTipText = "Fetch a public HTTPS page and attach its text"
            addActionListener { promptAndAttachWebPage() }
        }

    private val changesBarPanel =
        ChangesBar(project, changeSession, { footer.statusText = it }, ::revalidateComposer).also {
            it.component.name = "chat.changesBar"
        }

    val skillsBar =
        InvokedSkillsBar(
            onRemove = { skill ->
                onSkillRemoved(skill)
                footer.statusText = "/${skill.name} removed from the next message."
            },
            onRevalidate = ::revalidateComposer,
        ).also { it.component.name = "chat.invokedSkillsBar" }

    val returnsBar =
        AgentReturnsBar(project, onOpenAgentFile, ::revalidateComposer).also {
            it.component.name = "chat.agentReturnsBar"
        }

    private val inputCard =
        RoundedPanel(
            BorderLayout(0, JBUI.scale(4)),
            fill = { UIUtil.getTextFieldBackground() },
            stroke = { if (input.hasFocus()) ChatColors.accent else ChatColors.separator },
        ).apply {
            border = JBUI.Borders.empty(JBUI.scale(7), JBUI.scale(8))
            add(
                JBScrollPane(input).apply {
                    border = JBUI.Borders.empty()
                    viewportBorder = JBUI.Borders.empty()
                    background = UIUtil.getTextFieldBackground()
                    viewport.background = UIUtil.getTextFieldBackground()
                    horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
                    verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
                },
                BorderLayout.CENTER,
            )
            add(
                JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
                    isOpaque = false
                    add(webFetchButton)
                    add(attachButton)
                    add(sendButton)
                },
                BorderLayout.SOUTH,
            )
        }

    private val composerTop: JPanel =
        JPanel(BorderLayout(0, JBUI.scale(5))).apply {
            isOpaque = false
            add(
                JPanel(BorderLayout(0, JBUI.scale(5))).apply {
                    isOpaque = false
                    add(changesBarPanel.component, BorderLayout.NORTH)
                    add(returnsBar.component, BorderLayout.SOUTH)
                },
                BorderLayout.NORTH,
            )
            add(
                JPanel(BorderLayout(0, JBUI.scale(5))).apply {
                    isOpaque = false
                    add(skillsBar.component, BorderLayout.NORTH)
                    add(attachments.component, BorderLayout.CENTER)
                },
                BorderLayout.CENTER,
            )
        }

    private val composerRoot: JPanel =
        JPanel(BorderLayout(0, JBUI.scale(5))).apply {
            name = "chat.composer"
            isOpaque = false
            border =
                BorderFactory.createCompoundBorder(
                    JBUI.Borders.customLineTop(ChatColors.separator),
                    JBUI.Borders.empty(9, 12, 10, 12),
                )
            add(composerTop, BorderLayout.NORTH)
            add(inputCard, BorderLayout.CENTER)
            add(footer.component, BorderLayout.SOUTH)
        }

    val component: JComponent get() = composerRoot

    var draftText: String
        get() = input.text
        set(value) {
            input.text = value
            if (value.isNotEmpty()) {
                input.caretPosition = input.document.length
            }
        }

    init {
        sendButton.addActionListener { onSend() }
        installInputListeners()
        AgentMentionPopup(project, input).install()
        SessionOptionPopup(input, onSessionOption).install()
        SkillMentionPopup(project, input, activeSkills, onSkillAdded).install()
        changesBarPanel.update(changeSession.changedFileCount)
    }

    fun setBusy(busy: Boolean) {
        sendButton.isEnabled = !busy
    }

    fun clearPendingInputs() {
        attachments.clear()
        returnsBar.clear()
        skillsBar.clear()
    }

    fun focusInput() {
        input.requestFocusInWindow()
    }

    fun updateChangedFiles(count: Int) {
        changesBarPanel.update(count)
    }

    private fun revalidateComposer() {
        composerRoot.revalidate()
        composerRoot.repaint()
    }

    private fun installInputListeners() {
        input.addKeyListener(
            object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    val history = currentPromptHistory()
                    when {
                        e.keyCode == KeyEvent.VK_ENTER &&
                            ComposerSubmitSuppression.consumeSuppressedSubmit(input) ->
                            e.consume()
                        e.keyCode == KeyEvent.VK_ENTER && e.isShiftDown -> {
                            e.consume()
                            input.replaceSelection("\n")
                        }
                        e.keyCode == KeyEvent.VK_ENTER -> {
                            e.consume()
                            onSend()
                        }
                        e.modifiersEx == 0 && e.keyCode == KeyEvent.VK_UP ->
                            history.previous(input.text)?.let {
                                e.consume()
                                draftText = it
                            }
                        e.modifiersEx == 0 && e.keyCode == KeyEvent.VK_DOWN ->
                            history.next()?.let {
                                e.consume()
                                draftText = it
                            }
                    }
                }
            },
        )
        input.addFocusListener(
            object : FocusAdapter() {
                override fun focusGained(e: FocusEvent) = inputCard.repaint()

                override fun focusLost(e: FocusEvent) = inputCard.repaint()
            },
        )
    }

    private fun promptAndAttachWebPage() {
        val url =
            Messages.showInputDialog(
                project,
                "Enter a public HTTPS address:",
                "Attach Web Page",
                null,
            )
        if (!url.isNullOrBlank()) attachWebPage(url)
    }

    private fun attachWebPage(url: String) {
        val targetChat = currentChatId()
        webFetchButton.isEnabled = false
        footer.statusText = "Fetching web page..."
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { WebFetch.fetch(url) }
            ApplicationManager.getApplication().invokeLater(
                {
                    webFetchButton.isEnabled = true
                    if (currentChatId() != targetChat) return@invokeLater
                    result.fold(
                        onSuccess = { page ->
                            attachments.add(
                                body = "Web page: ${page.url}\n\n${page.text}",
                                summary = "Web page: ${page.url}",
                                filePath = null,
                            )
                        },
                        onFailure = { footer.statusText = "Could not fetch page: ${it.message}" },
                    )
                },
                project.disposed,
            )
        }
    }
}
