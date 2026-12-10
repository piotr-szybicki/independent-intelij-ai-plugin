package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalScope
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.KeyEvent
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
    private val customLimitField = JTextField().apply { name = "approval.customMaxTokens" }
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
    private var settled = false

    init {
        getAccessibleContext().accessibleName = "Approval required: $title"
        body.setHtml(summaryHtml)

        if (onDecision != null && request != null) {
            buildControls(request)
        }

        val stack =
            JPanel(VerticalLayout(JBUI.scale(8), VerticalLayout.FILL)).apply {
                isOpaque = false
                add(
                    JBLabel("APPROVAL REQUIRED • ${title.uppercase(Locale.ROOT)}").apply {
                        font = JBFont.small().asBold()
                        foreground = ChatColors.warning
                    },
                )
                add(body)
                add(controls)
                add(result)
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
        if (request is ApprovalRequest.MaxTokensLimit && request.suggestedLimit <= request.currentLimit) {
            customLimitField.text = request.currentLimit.toString()
            customLimitField.getAccessibleContext().accessibleName = "New max tokens limit"
            val limitRow =
                JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(JBLabel("New max tokens:"), BorderLayout.WEST)
                    add(customLimitField, BorderLayout.CENTER)
                }
            controls.add(limitRow)
        }

        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply { isOpaque = false }

        val denyButton =
            JButton(denyLabel(request)).apply {
                name = "approval.deny"
                mnemonic = KeyEvent.VK_D
                toolTipText = "Deny (Esc)"
                getAccessibleContext().accessibleName = denyLabel(request)
                addActionListener { submit(ApprovalDecision.Denied()) }
            }
        buttons.add(denyButton)

        val approveText = approveLabel(request)
        val approveButton =
            JButton(approveText).apply {
                name = "approval.approve"
                mnemonic = KeyEvent.VK_R
                getAccessibleContext().accessibleName = approveText
                addActionListener { submitPrimaryApproval(request) }
            }
        buttons.add(approveButton)

        when (request) {
            is ApprovalRequest.ShellCommand -> {
                buttons.add(
                    JButton("Always for this chat").apply {
                        name = "approval.alwaysChat"
                        mnemonic = KeyEvent.VK_A
                        getAccessibleContext().accessibleName = "Always for this chat"
                        addActionListener {
                            submit(ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
                        }
                    },
                )
            }
            is ApprovalRequest.McpTool -> {
                buttons.add(
                    JButton("Always this tool").apply {
                        name = "approval.alwaysTool"
                        getAccessibleContext().accessibleName = "Always this tool"
                        addActionListener {
                            submit(ApprovalDecision.Approved(ApprovalScope.ALWAYS_THIS_TOOL))
                        }
                    },
                )
                buttons.add(
                    JButton("Always any MCP tool").apply {
                        name = "approval.alwaysChat"
                        getAccessibleContext().accessibleName = "Always any MCP tool"
                        addActionListener {
                            submit(ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT))
                        }
                    },
                )
            }
            else -> Unit
        }

        controls.add(buttons)

        if (supportsDenyMessage(request)) {
            denyMessageField.putClientProperty(
                "JTextField.placeholderText",
                "Or deny with a message to the model...",
            )
            denyMessageField.getAccessibleContext().accessibleName = "Deny with message to the model"
            val sendDeny =
                JButton("Deny & Send").apply {
                    name = "approval.denySend"
                    getAccessibleContext().accessibleName = "Deny and send message"
                    addActionListener { submitDenyWithMessage() }
                }
            denyMessageField.addActionListener { submitDenyWithMessage() }
            val inputRow =
                JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(denyMessageField, BorderLayout.CENTER)
                    add(sendDeny, BorderLayout.EAST)
                }
            controls.add(inputRow)
        }
    }

    private fun submitPrimaryApproval(request: ApprovalRequest) {
        if (request is ApprovalRequest.MaxTokensLimit && request.suggestedLimit <= request.currentLimit) {
            val parsed =
                customLimitField.text
                    .trim()
                    .toIntOrNull()
                    ?.takeIf { it > 0 }
            if (parsed == null) {
                customLimitField.requestFocusInWindow()
                return
            }
            submit(ApprovalDecision.Approved(ApprovalScope.ONCE, customValue = parsed))
            return
        }
        submit(ApprovalDecision.Approved(ApprovalScope.ONCE))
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
        revalidate()
        repaint()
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
                        ApprovalScope.ONCE ->
                            decision.customValue?.let { "Approved (limit: $it)" } ?: "Approved"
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
                is ApprovalRequest.ShellCommand ->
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
                is ApprovalRequest.McpTool ->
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
                is ApprovalRequest.IdeAction ->
                    buildString {
                        append("<div><b>${escape(request.label)}</b> ")
                        append("<span style=\"color:$mutedHex;\">(${escape(request.actionId)})</span></div>")
                        request.reason?.let {
                            append("<div style=\"margin-top:4px;\">Why: ${escape(it)}</div>")
                        }
                        append("<div style=\"color:$mutedHex;font-size:90%;margin-top:4px;\">")
                        append(
                            "Runs against the current project and editor with your permissions. " +
                                "Use IDE Undo to revert.",
                        )
                        append("</div>")
                    }
                is ApprovalRequest.LibrarySources ->
                    buildString {
                        append("<div>Download and attach sources for <b>${escape(request.library)}</b></div>")
                        append("<div style=\"color:$mutedHex;font-size:90%;margin-top:4px;\">")
                        append("Action: ${escape(request.actionLabel)} &middot; Waits up to ${request.timeoutSeconds}s")
                        append("<br>Downloads over the network and modifies your project's library configuration.")
                        append("</div>")
                    }
                is ApprovalRequest.ToolCallLimit ->
                    buildString {
                        append(
                            "<div>The assistant has made <b>${request.usedRounds}</b> rounds of tool calls " +
                                "on this message and is still going.</div>",
                        )
                        append("<div style=\"color:$mutedHex;font-size:90%;margin-top:4px;\">")
                        append("Keep going to continue from here, or stop to end the turn.")
                        append("</div>")
                    }
                is ApprovalRequest.MaxTokensLimit ->
                    buildString {
                        if (request.suggestedLimit > request.currentLimit) {
                            append(
                                "<div>The reply was cut off at the <b>${request.currentLimit}</b>-token " +
                                    "output limit. Continue at <b>${request.suggestedLimit}</b> tokens?</div>",
                            )
                        } else {
                            append(
                                "<div>The reply was cut off at the <b>${request.currentLimit}</b>-token " +
                                    "output limit. Enter a new limit to continue, or stop here.</div>",
                            )
                        }
                    }
            }
        }

        private fun approveLabel(request: ApprovalRequest): String =
            when (request) {
                is ApprovalRequest.LibrarySources -> "Download"
                is ApprovalRequest.ToolCallLimit -> "Keep Going"
                is ApprovalRequest.MaxTokensLimit -> "Continue"
                else -> "Run"
            }

        private fun denyLabel(request: ApprovalRequest): String =
            when (request) {
                is ApprovalRequest.ToolCallLimit,
                is ApprovalRequest.MaxTokensLimit,
                -> "Stop Here"
                else -> "Deny"
            }

        private fun supportsDenyMessage(request: ApprovalRequest): Boolean =
            request is ApprovalRequest.ShellCommand ||
                request is ApprovalRequest.McpTool ||
                request is ApprovalRequest.IdeAction ||
                request is ApprovalRequest.LibrarySources

        private fun escape(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
