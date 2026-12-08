package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.HistoryCompaction
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.SessionUsage
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.util.Locale
import javax.swing.JComponent
import javax.swing.JPanel
import kotlin.math.roundToInt

internal class ChatStatusFooter {
    private val statusLabel =
        JBLabel(" ").apply {
            name = "chat.statusLabel"
            font = JBFont.small()
            foreground = ChatColors.muted
        }

    private val usageLabel =
        JBLabel().apply {
            name = "chat.usageLabel"
            font = JBFont.small()
            foreground = ChatColors.muted
        }

    private val contextLabel =
        JBLabel().apply {
            name = "chat.contextLabel"
            font = JBFont.small()
            foreground = ChatColors.muted
        }

    private val meterRow =
        JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(10), 0)).apply {
            isOpaque = false
            add(contextLabel)
            add(usageLabel)
        }

    val component: JComponent =
        JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(statusLabel, BorderLayout.CENTER)
            add(meterRow, BorderLayout.EAST)
        }

    var statusText: String
        get() = statusLabel.text
        set(value) {
            statusLabel.text = value
        }

    fun clearStatus() {
        statusLabel.text = " "
    }

    fun showUsage(total: SessionUsage) {
        usageLabel.text =
            if (total.isEmpty) {
                ""
            } else {
                buildString {
                    append(
                        "Input ${ChatTokenFormatter.format(total.totalInputTokens)}   " +
                            "Output ${ChatTokenFormatter.format(total.outputTokens)}",
                    )
                    total.cacheHitRate?.let { append("   Cache ${(it * 100).roundToInt()}%") }
                }
            }
        usageLabel.toolTipText =
            if (total.isEmpty) {
                null
            } else {
                buildString {
                    append("<html>Tokens used in this chat, over ${total.requests} request(s):<br><br>")
                    append("Input, billed in full: ${"%,d".format(Locale.ROOT, total.inputTokens)}<br>")
                    append("Written to the cache: ${"%,d".format(Locale.ROOT, total.cacheWriteTokens)}<br>")
                    append("Read from the cache: ${"%,d".format(Locale.ROOT, total.cacheReadTokens)}<br>")
                    append("Input in total: ${"%,d".format(Locale.ROOT, total.totalInputTokens)}<br>")
                    append("Output: ${"%,d".format(Locale.ROOT, total.outputTokens)}<br><br>")
                    append("A request that failed is not counted.</html>")
                }
            }
    }

    fun showContext(
        used: Int,
        window: Int,
        anchored: Boolean,
    ) {
        if (used <= 0) {
            contextLabel.text = ""
            contextLabel.toolTipText = null
            return
        }

        val share = if (window > 0) used.toDouble() / window else null
        contextLabel.text =
            buildString {
                append("Context ${ChatTokenFormatter.format(used)}")
                if (window > 0) append(" / ${ChatTokenFormatter.format(window)}")
                share?.let { append("  ${(it * 100).roundToInt()}%") }
            }
        contextLabel.foreground =
            when {
                share == null -> ChatColors.muted
                share >= CONTEXT_FULL -> ChatColors.error
                share >= HistoryCompaction.COMPACT_ABOVE -> ChatColors.warning
                else -> ChatColors.muted
            }
        contextLabel.toolTipText =
            buildString {
                append("<html>Context in use: ${"%,d".format(Locale.ROOT, used)} tokens")
                if (window > 0) append(" of ${"%,d".format(Locale.ROOT, window)}")
                append(".<br><br>")
                append("What the next request would send: the system prompt, the tool ")
                append("descriptions and the whole conversation. Unlike the token counts beside ")
                append("it, this is not a running total -- it falls when the history is ")
                append("compacted.<br><br>")
                if (anchored) {
                    append("Measured from what the provider counted for the last request, plus an ")
                    append("estimate of what has been added since.")
                } else {
                    append("Estimated: no request has been counted for this conversation yet.")
                }
                if (window > 0) {
                    val at = (HistoryCompaction.COMPACT_ABOVE * 100).roundToInt()
                    append("<br><br>Older tool output starts being dropped above $at%.")
                }
                append("</html>")
            }
    }

    private companion object {
        private const val CONTEXT_FULL = 0.85
    }
}
