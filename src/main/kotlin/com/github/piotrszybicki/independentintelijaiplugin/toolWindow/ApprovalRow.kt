package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalScope
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.Locale
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.KeyStroke

internal class ApprovalRow(
    private val request: ApprovalRequest?,
    private val title: String,
    summaryHtml: String,
    private val onDecision: ((ApprovalDecision) -> Unit)?,
    savedStatus: String? = null,
) : ChatRow(BorderLayout()) {
    private val body = HtmlTextPane()
    private val denyMessageField = JTextField().apply { name = "approval.denyMessage" }
    private val controls =
        JPanel(VerticalLayout(JBUI.scale(6), VerticalLayout.FILL)).apply {
            name = "approval.controls"
            isOpaque = false
        }
    private val result =
        JBLabel().apply {
            font = JBFont.small()
            foreground = ChatColors.muted
            isVisible = false
        }
    private val header =
        JBLabel().apply {
            font = JBFont.small().asBold()
            foreground = ChatColors.warning
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
    private var expanded = true
    private var settled = false

    init {
        getAccessibleContext().accessibleName = "Approval required: $title"
        body.setHtml(summaryHtml)
        updateHeaderText()
        header.addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    setExpanded(!expanded)
                }
            },
        )

        if (onDecision != null && request != null) {
            buildControls(request)
        }

        val headerRow =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(header)
                add(result)
            }

        val stack =
            JPanel(VerticalLayout(JBUI.scale(8), VerticalLayout.FILL)).apply {
                isOpaque = false
                add(headerRow)
                add(body)
                add(controls)
            }

        val card =
            RoundedPanel(BorderLayout(), fill = { ChatColors.card }, stroke = { ChatColors.cardBorder }).apply {
                border = JBUI.Borders.empty(JBUI.scale(12))
                add(stack, BorderLayout.CENTER)
            }
        card.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            "approval.deny",
        )
        card.actionMap.put(
            "approval.deny",
            object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent?) {
                    if (!settled && onDecision != null) {
                        submit(ApprovalDecision.Denied())
                    }
                }
            },
        )
        add(card, BorderLayout.CENTER)

        if (onDecision == null) {
            settle(savedStatus ?: "Expired (not run)")
        }
    }

    private fun buildControls(request: ApprovalRequest) {
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply { isOpaque = false }
        buttons.add(
            actionButton(denyLabel(request), "approval.deny", KeyEvent.VK_D, "Deny (Esc)") {
                submit(ApprovalDecision.Denied())
            },
        )
        buttons.add(
            actionButton(approveLabel(request), "approval.approve", KeyEvent.VK_R) {
                submit(ApprovalDecision.Approved(ApprovalScope.ONCE))
            },
        )
        addScopeButtons(buttons, request)
        controls.add(buttons)
        if (supportsDenyMessage(request)) controls.add(buildDenyMessageRow())
    }

    private fun actionButton(
        text: String,
        componentName: String,
        mnemonicKey: Int? = null,
        tooltip: String? = null,
        onClick: () -> Unit,
    ): JButton =
        JButton(text).apply {
            name = componentName
            if (mnemonicKey != null) mnemonic = mnemonicKey
            if (tooltip != null) toolTipText = tooltip
            getAccessibleContext().accessibleName = text
            addActionListener { onClick() }
        }

    private fun addScopeButtons(
        buttons: JPanel,
        request: ApprovalRequest,
    ) {
        when (request) {
            is ApprovalRequest.ShellCommand ->
                buttons.add(
                    actionButton("Always for this chat", "approval.alwaysChat", KeyEvent.VK_A) {
                        submit(ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
                    },
                )
            is ApprovalRequest.McpTool -> {
                buttons.add(
                    actionButton("Always this tool", "approval.alwaysTool") {
                        submit(ApprovalDecision.Approved(ApprovalScope.ALWAYS_THIS_TOOL))
                    },
                )
                buttons.add(
                    actionButton("Always any MCP tool", "approval.alwaysChat") {
                        submit(ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
                    },
                )
            }
            else -> Unit
        }
    }

    private fun buildDenyMessageRow(): JPanel {
        denyMessageField.putClientProperty("JTextField.placeholderText", "Or deny with a message to the model...")
        denyMessageField.getAccessibleContext().accessibleName = "Deny with message to the model"
        denyMessageField.addActionListener { submitDenyWithMessage() }
        val sendDeny = actionButton("Deny & Send", "approval.denySend") { submitDenyWithMessage() }
        sendDeny.getAccessibleContext().accessibleName = "Deny and send message"
        return JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(denyMessageField, BorderLayout.CENTER)
            add(sendDeny, BorderLayout.EAST)
        }
    }

    private fun submitDenyWithMessage() {
        val message = denyMessageField.text.trim()
        if (message.isNotEmpty()) {
            submit(ApprovalDecision.Denied(message))
        } else {
            denyMessageField.requestFocusInWindow()
        }
    }

    private fun submit(decision: ApprovalDecision) {
        if (settled) return
        settle(formatDecision(decision))
        onDecision?.invoke(decision)
    }

    fun settle(statusText: String) {
        settled = true
        controls.isVisible = false
        result.text = statusText
        result.isVisible = true
        getAccessibleContext().accessibleDescription = statusText
        setExpanded(false)
    }

    private fun setExpanded(value: Boolean) {
        expanded = value
        body.isVisible = value
        updateHeaderText()
        revalidate()
        repaint()
    }

    private fun updateHeaderText() {
        val chevron = if (expanded) "▾" else "▸"
        header.text = "$chevron APPROVAL REQUIRED • ${title.uppercase(Locale.ROOT)}"
    }

    override fun applyAvailableWidth(width: Int) {
        body.applyWidth((width - JBUI.scale(24)).coerceAtLeast(1))
    }

    override fun toMarkdown(): String = "**$title**\n\n${result.text}"

    companion object {
        fun formatDecision(decision: ApprovalDecision): String =
            when (decision) {
                is ApprovalDecision.Approved ->
                    when (decision.scope) {
                        ApprovalScope.ONCE -> "Approved"
                        ApprovalScope.ALWAYS_THIS_TOOL -> "Approved (Always this tool)"
                        ApprovalScope.ALWAYS_CATEGORY_IN_CHAT -> "Approved (Always for this chat)"
                    }
                is ApprovalDecision.Denied ->
                    decision.message?.takeIf { it.isNotBlank() }?.let { "Denied: $it" } ?: "Denied"
                ApprovalDecision.Cancelled -> "Cancelled"
            }

        fun formatSummaryHtml(request: ApprovalRequest): String {
            val codeBg = ChatColors.hex(ChatColors.codeBackground)
            val mutedHex = ChatColors.hex(ChatColors.muted)
            return when (request) {
                is ApprovalRequest.ShellCommand -> formatShellSummary(request, codeBg, mutedHex)
                is ApprovalRequest.ShellInput -> formatShellInputSummary(request, codeBg, mutedHex)
                is ApprovalRequest.McpTool -> formatMcpSummary(request, codeBg, mutedHex)
                is ApprovalRequest.IdeAction -> formatIdeActionSummary(request, mutedHex)
                is ApprovalRequest.LibrarySources -> formatLibrarySourcesSummary(request, mutedHex)
                is ApprovalRequest.ToolCallLimit -> formatToolLimitSummary(request, mutedHex)
            }
        }

        private fun formatShellSummary(
            request: ApprovalRequest.ShellCommand,
            codeBg: String,
            mutedHex: String,
        ): String =
            buildString {
                append("<pre style=\"background:$codeBg;padding:6px;margin:4px 0;\">")
                append(escape(request.command))
                append("</pre>")
                append("<div style=\"color:$mutedHex;font-size:90%;\">")
                append("Directory: <code>${escape(request.workingDirectory)}</code>")
                append(" &middot; Shell: ${escape(request.shellDialect)}")
                append("<br>${escape(request.waitDescription)}")
                append("<br>Runs with your account's permissions and is not limited to the project.")
                append("</div>")
            }

        private fun formatShellInputSummary(
            request: ApprovalRequest.ShellInput,
            codeBg: String,
            mutedHex: String,
        ): String =
            buildString {
                val displayed = if (request.isPasswordPrompt) "********" else request.text
                append("<div>Send input to PID <b>${request.pid}</b>:</div>")
                append("<pre style=\"background:$codeBg;padding:6px;margin:4px 0;\">")
                append(escape(displayed))
                append("</pre>")
                append("<div style=\"color:$mutedHex;font-size:90%;\">")
                append("Command: <code>${escape(request.command)}</code>")
                if (request.isPasswordPrompt) {
                    append("<br>Input is masked because the prompt looks like a password request.")
                }
                append("</div>")
            }

        private fun formatMcpSummary(
            request: ApprovalRequest.McpTool,
            codeBg: String,
            mutedHex: String,
        ): String =
            buildString {
                append("<div><b>${escape(request.mcpToolName)}</b> on server ")
                append("<b>${escape(request.serverName)}</b></div>")
                append("<pre style=\"background:$codeBg;padding:6px;margin:4px 0;\">")
                append(escape(request.formattedArguments))
                append("</pre>")
                append("<div style=\"color:$mutedHex;font-size:90%;\">")
                if (request.isStdio) {
                    append(
                        "Runs as a local process (<code>${escape(request.targetOrUrl)}</code>) " +
                            "with your account's permissions.",
                    )
                } else {
                    append(
                        "Arguments are sent to <code>${escape(request.targetOrUrl)}</code>, " +
                            "which is outside this machine.",
                    )
                }
                append("</div>")
            }

        private fun formatIdeActionSummary(
            request: ApprovalRequest.IdeAction,
            mutedHex: String,
        ): String =
            buildString {
                append("<div><b>${escape(request.label)}</b> ")
                append("<span style=\"color:$mutedHex;\">(${escape(request.actionId)})</span></div>")
                request.reason?.let {
                    append("<div style=\"margin-top:4px;\">Why: ${escape(it)}</div>")
                }
                append("<div style=\"color:$mutedHex;font-size:90%;margin-top:4px;\">")
                append("Runs against the current project and editor with your permissions. Use IDE Undo to revert.")
                append("</div>")
            }

        private fun formatLibrarySourcesSummary(
            request: ApprovalRequest.LibrarySources,
            mutedHex: String,
        ): String =
            buildString {
                append("<div>Download and attach sources for <b>${escape(request.library)}</b></div>")
                append("<div style=\"color:$mutedHex;font-size:90%;margin-top:4px;\">")
                append("Action: ${escape(request.actionLabel)} &middot; Waits up to ${request.timeoutSeconds}s")
                append("<br>Downloads over the network and modifies your project's library configuration.")
                append("</div>")
            }

        private fun formatToolLimitSummary(
            request: ApprovalRequest.ToolCallLimit,
            mutedHex: String,
        ): String =
            buildString {
                append(
                    "<div>The assistant has made <b>${request.usedRounds}</b> rounds of tool calls " +
                        "on this message and is still going.</div>",
                )
                append("<div style=\"color:$mutedHex;font-size:90%;margin-top:4px;\">")
                append("Keep going to continue from here, or stop to end the turn.")
                append("</div>")
            }

        private fun approveLabel(request: ApprovalRequest): String =
            when (request) {
                is ApprovalRequest.ShellInput -> "Send"
                is ApprovalRequest.LibrarySources -> "Download"
                is ApprovalRequest.ToolCallLimit -> "Keep Going"
                else -> "Run"
            }

        private fun denyLabel(request: ApprovalRequest): String =
            when (request) {
                is ApprovalRequest.ToolCallLimit -> "Stop Here"
                else -> "Deny"
            }

        private fun supportsDenyMessage(request: ApprovalRequest): Boolean =
            request is ApprovalRequest.ShellCommand ||
                request is ApprovalRequest.ShellInput ||
                request is ApprovalRequest.McpTool ||
                request is ApprovalRequest.IdeAction ||
                request is ApprovalRequest.LibrarySources

        private fun escape(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
