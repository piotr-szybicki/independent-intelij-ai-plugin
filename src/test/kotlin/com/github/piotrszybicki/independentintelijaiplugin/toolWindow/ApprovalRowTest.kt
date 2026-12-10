package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalScope
import com.github.piotrszybicki.independentintelijaiplugin.ui.requireComponent
import com.github.piotrszybicki.independentintelijaiplugin.ui.runOnEdt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTextField

class ApprovalRowTest {
    private val shellRequest =
        ApprovalRequest.ShellCommand(
            id = "call-1",
            conversationId = "chat-1",
            command = "./gradlew test",
            workingDirectory = "/repo",
            shellDialect = "PowerShell",
            waitDescription = "Waits until finished",
        )

    @Test
    fun `clicking Run approves once and settles the card`() =
        runOnEdt {
            var decision: ApprovalDecision? = null
            val row =
                ApprovalRow(
                    request = shellRequest,
                    title = shellRequest.title,
                    summaryHtml = ApprovalRow.formatSummaryHtml(shellRequest),
                    onDecision = { decision = it },
                )
            row.requireComponent<JButton>("approval.approve").doClick()
            assertEquals(ApprovalDecision.Approved(ApprovalScope.ONCE), decision)
            assertFalse(row.requireComponent<JPanel>("approval.controls").isVisible)
            assertTrue(row.toMarkdown().contains("Approved"))
        }

    @Test
    fun `clicking Always for this chat approves with category scope`() =
        runOnEdt {
            var decision: ApprovalDecision? = null
            val row =
                ApprovalRow(
                    request = shellRequest,
                    title = shellRequest.title,
                    summaryHtml = ApprovalRow.formatSummaryHtml(shellRequest),
                    onDecision = { decision = it },
                )
            row.requireComponent<JButton>("approval.alwaysChat").doClick()
            assertEquals(ApprovalDecision.Approved(ApprovalScope.ALWAYS_CATEGORY_IN_CHAT), decision)
            assertTrue(row.toMarkdown().contains("Always for this chat"))
        }

    @Test
    fun `deny with message trims text and ignores blank input`() =
        runOnEdt {
            var decision: ApprovalDecision? = null
            val row =
                ApprovalRow(
                    request = shellRequest,
                    title = shellRequest.title,
                    summaryHtml = ApprovalRow.formatSummaryHtml(shellRequest),
                    onDecision = { decision = it },
                )
            val input = row.requireComponent<JTextField>("approval.denyMessage")
            val send = row.requireComponent<JButton>("approval.denySend")
            send.doClick()
            assertEquals(null, decision)
            input.text = "  use --offline instead  "
            send.doClick()
            assertEquals(ApprovalDecision.Denied("use --offline instead"), decision)
            assertTrue(row.toMarkdown().contains("Denied: use --offline instead"))
        }

    @Test
    fun `restored approval shows expired status without active controls`() =
        runOnEdt {
            val row =
                ApprovalRow(
                    request = null,
                    title = "Run Shell Command",
                    summaryHtml = "<pre>echo hi</pre>",
                    onDecision = null,
                    savedStatus = "Expired (not run)",
                )
            assertFalse(row.requireComponent<JPanel>("approval.controls").isVisible)
            assertTrue(row.toMarkdown().contains("Expired (not run)"))
        }

    @Test
    fun `max tokens custom limit validates positive integer`() =
        runOnEdt {
            var decision: ApprovalDecision? = null
            val req =
                ApprovalRequest.MaxTokensLimit(
                    id = "max-1",
                    conversationId = "chat-1",
                    currentLimit = 4096,
                    suggestedLimit = 4096,
                )
            val row =
                ApprovalRow(
                    request = req,
                    title = req.title,
                    summaryHtml = ApprovalRow.formatSummaryHtml(req),
                    onDecision = { decision = it },
                )
            val field = row.requireComponent<JTextField>("approval.customMaxTokens")
            val approve = row.requireComponent<JButton>("approval.approve")
            field.text = "0"
            approve.doClick()
            assertEquals(null, decision)

            field.text = "8192"
            approve.doClick()
            assertEquals(ApprovalDecision.Approved(ApprovalScope.ONCE, customValue = 8192), decision)
        }
}
