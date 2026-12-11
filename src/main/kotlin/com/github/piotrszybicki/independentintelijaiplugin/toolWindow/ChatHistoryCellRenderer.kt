package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryEntry
import com.intellij.ui.components.JBLabel
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.BorderFactory
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

internal class ChatHistoryCellRenderer(
    private val currentId: () -> String,
    private val separatorBefore: () -> Set<String>,
    private val summarizingIds: () -> Set<String>,
) : ListCellRenderer<ChatHistoryEntry> {
    private val badge = PillLabel()
    private val activeBadge = PillLabel()
    private val titleLabel = JBLabel()
    private val metaLabel = JBLabel()

    private val titleRow =
        JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            val leading =
                JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                    isOpaque = false
                    add(badge)
                }
            add(leading, BorderLayout.WEST)
            add(titleLabel, BorderLayout.CENTER)
            add(activeBadge, BorderLayout.EAST)
        }

    private val contentPanel =
        JPanel(BorderLayout(0, JBUI.scale(3))).apply {
            isOpaque = false
            add(titleRow, BorderLayout.NORTH)
            add(metaLabel, BorderLayout.SOUTH)
        }

    private val cardPanel =
        object : JPanel(BorderLayout()) {
            var fillColor: Color? = null
            var strokeColor: Color? = null
            var accentStripeColor: Color? = null

            init {
                isOpaque = false
                add(contentPanel, BorderLayout.CENTER)
            }

            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    val arc = ChatMetrics.smallArc
                    fillColor?.let { color ->
                        g2.color = color
                        g2.fillRoundRect(0, 0, width, height, arc, arc)
                    }
                    strokeColor?.let { color ->
                        g2.color = color
                        g2.stroke = BasicStroke(1f)
                        g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
                    }
                    accentStripeColor?.let { color ->
                        val stripeWidth = JBUI.scale(3)
                        val inset = JBUI.scale(5)
                        g2.color = color
                        g2.fillRoundRect(
                            JBUI.scale(2),
                            inset,
                            stripeWidth,
                            (height - inset * 2).coerceAtLeast(JBUI.scale(8)),
                            stripeWidth,
                            stripeWidth,
                        )
                    }
                } finally {
                    g2.dispose()
                }
            }
        }

    private val rowContainer =
        object : JPanel(BorderLayout()) {
            var entry: ChatHistoryEntry? = null
            var hasTopSeparator: Boolean = false
            var isRowSelected: Boolean = false

            init {
                isOpaque = true
                add(cardPanel, BorderLayout.CENTER)
            }

            override fun paintComponent(g: Graphics) {
                super.paintComponent(g)
                val item = entry ?: return
                val g2 = g.create() as Graphics2D
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

                    if (hasTopSeparator) {
                        g2.color = ChatColors.separator
                        g2.drawLine(JBUI.scale(8), JBUI.scale(3), width - JBUI.scale(8), JBUI.scale(3))
                    }

                    if (item.depth > 0) {
                        val step = JBUI.scale(TREE_INDENT_STEP)
                        val baseLeft = JBUI.scale(BASE_LEFT_PADDING)
                        val guideColor =
                            if (isRowSelected) {
                                ChatColors.mix(background, ChatColors.foreground, 0.35)
                            } else {
                                ChatColors.mix(ChatColors.separator, ChatColors.accent, 0.38)
                            }
                        g2.color = guideColor
                        g2.stroke = BasicStroke(1.25f)

                        for (level in 0 until item.depth - 1) {
                            if (item.ancestorContinues.getOrElse(level) { false }) {
                                val x = baseLeft + level * step + step / 2
                                g2.drawLine(x, 0, x, height)
                            }
                        }

                        val branchX = baseLeft + (item.depth - 1) * step + step / 2
                        val midY = cardPanel.y + cardPanel.height / 2
                        val branchEnd = baseLeft + item.depth * step - JBUI.scale(4)
                        val radius = JBUI.scale(5)

                        if (item.isLastChild) {
                            g2.drawLine(branchX, 0, branchX, (midY - radius).coerceAtLeast(0))
                            g2.drawArc(branchX, midY - radius * 2, radius * 2, radius * 2, 180, 90)
                            g2.drawLine(branchX + radius, midY, branchEnd, midY)
                        } else {
                            g2.drawLine(branchX, 0, branchX, height)
                            g2.drawLine(branchX, midY, branchEnd, midY)
                        }
                    }
                } finally {
                    g2.dispose()
                }
            }
        }

    override fun getListCellRendererComponent(
        list: JList<out ChatHistoryEntry>,
        value: ChatHistoryEntry,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean,
    ): Component {
        val chat = value.chat
        val isCurrent = chat.id == currentId()
        val isSub = value.isSubConversation
        val isSummarizing = chat.id in summarizingIds()
        val hasSeparator = chat.id in separatorBefore()

        rowContainer.entry = value
        rowContainer.hasTopSeparator = hasSeparator
        rowContainer.isRowSelected = isSelected
        rowContainer.background = if (isSelected) list.selectionBackground else ChatColors.background

        val topPad =
            when {
                hasSeparator -> JBUI.scale(10)
                isSub -> JBUI.scale(2)
                else -> JBUI.scale(4)
            }
        val bottomPad = if (isSub) JBUI.scale(3) else JBUI.scale(4)
        val leftPad = JBUI.scale(BASE_LEFT_PADDING) + value.depth * JBUI.scale(TREE_INDENT_STEP)
        rowContainer.border = JBUI.Borders.empty(topPad, leftPad, bottomPad, JBUI.scale(8))

        val cardLeftPad = if (isCurrent) JBUI.scale(11) else JBUI.scale(9)
        val cardVertPad = if (isSub) JBUI.scale(5) else JBUI.scale(7)
        cardPanel.border = JBUI.Borders.empty(cardVertPad, cardLeftPad, cardVertPad, JBUI.scale(9))
        cardPanel.fillColor =
            when {
                isSelected -> null
                isCurrent -> ChatColors.mix(ChatColors.background, ChatColors.accent, 0.09)
                isSub -> ChatColors.card
                else -> null
            }
        cardPanel.strokeColor =
            when {
                isSelected -> null
                isCurrent -> ChatColors.mix(ChatColors.cardBorder, ChatColors.accent, 0.45)
                isSub -> ChatColors.cardBorder
                else -> null
            }
        cardPanel.accentStripeColor =
            when {
                isCurrent && !isSelected -> ChatColors.accent
                isCurrent && isSelected -> list.selectionForeground
                else -> null
            }

        val primaryFg = if (isSelected) list.selectionForeground else ChatColors.foreground
        val mutedFg =
            if (isSelected) {
                ChatColors.mix(list.selectionBackground, list.selectionForeground, 0.78)
            } else {
                ChatColors.muted
            }

        configureBadge(chat.agentName, isSub, isSelected, list)
        configureActiveBadge(isCurrent, isSelected, list)

        titleLabel.text = chat.title
        titleLabel.font = if (isSub) JBFont.regular() else JBFont.regular().asBold()
        titleLabel.foreground = primaryFg

        metaLabel.text = buildMetaText(value, isSummarizing)
        metaLabel.font = JBFont.small()
        metaLabel.foreground = mutedFg

        rowContainer.toolTipText = buildTooltip(value)
        return rowContainer
    }

    private fun configureBadge(
        agentName: String?,
        isSub: Boolean,
        isSelected: Boolean,
        list: JList<out ChatHistoryEntry>,
    ) {
        when {
            agentName != null -> {
                badge.isVisible = true
                badge.text = "@$agentName"
                badge.pillFill =
                    if (isSelected) {
                        ChatColors.mix(list.selectionBackground, list.selectionForeground, 0.22)
                    } else {
                        ChatColors.inlineCodeBackground
                    }
                badge.pillBorder =
                    if (isSelected) {
                        null
                    } else {
                        ChatColors.mix(ChatColors.inlineCodeBackground, ChatColors.accent, 0.35)
                    }
                badge.foreground = if (isSelected) list.selectionForeground else ChatColors.accent
            }
            isSub -> {
                badge.isVisible = true
                badge.text = "Sub-chat"
                badge.pillFill =
                    if (isSelected) {
                        ChatColors.mix(list.selectionBackground, list.selectionForeground, 0.22)
                    } else {
                        ChatColors.mix(ChatColors.background, ChatColors.accent, 0.14)
                    }
                badge.pillBorder =
                    if (isSelected) {
                        null
                    } else {
                        ChatColors.mix(ChatColors.cardBorder, ChatColors.accent, 0.35)
                    }
                badge.foreground = if (isSelected) list.selectionForeground else ChatColors.accent
            }
            else -> {
                badge.isVisible = false
            }
        }
    }

    private fun configureActiveBadge(
        isCurrent: Boolean,
        isSelected: Boolean,
        list: JList<out ChatHistoryEntry>,
    ) {
        activeBadge.isVisible = isCurrent
        if (!isCurrent) return
        activeBadge.text = "Current"
        activeBadge.pillFill =
            if (isSelected) {
                ChatColors.mix(list.selectionBackground, list.selectionForeground, 0.22)
            } else {
                ChatColors.mix(ChatColors.background, ChatColors.accent, 0.18)
            }
        activeBadge.pillBorder = null
        activeBadge.foreground = if (isSelected) list.selectionForeground else ChatColors.accent
    }

    private fun buildMetaText(
        entry: ChatHistoryEntry,
        isSummarizing: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        if (isSummarizing) {
            parts += "Summarizing title…"
        } else {
            parts += DateFormatUtil.formatPrettyDateTime(entry.chat.updatedAt)
        }
        if (entry.isSubConversation && entry.chat.agentName != null) {
            parts += "Sub-conversation"
        }
        if (entry.directChildCount > 0) {
            val noun = if (entry.directChildCount == 1) "sub-chat" else "sub-chats"
            parts += "${entry.directChildCount} $noun"
        }
        return parts.joinToString("  ·  ")
    }

    private fun buildTooltip(entry: ChatHistoryEntry): String {
        val kind =
            when {
                entry.chat.agentName != null && entry.isSubConversation -> "Sub-conversation (@${entry.chat.agentName})"
                entry.chat.agentName != null -> "Agent conversation (@${entry.chat.agentName})"
                entry.isSubConversation -> "Sub-conversation"
                else -> "Conversation"
            }
        return "$kind — ${entry.chat.title}"
    }

    private class PillLabel : JBLabel() {
        var pillFill: Color? = null
        var pillBorder: Color? = null

        init {
            isOpaque = false
            font = JBFont.small().asBold()
            border =
                BorderFactory.createCompoundBorder(
                    JBUI.Borders.emptyRight(4),
                    JBUI.Borders.empty(1, 6),
                )
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val rightGap = JBUI.scale(4)
                val w = (width - rightGap).coerceAtLeast(0)
                val h = height
                val arc = JBUI.scale(8)
                pillFill?.let { color ->
                    g2.color = color
                    g2.fillRoundRect(0, 0, w, h, arc, arc)
                }
                pillBorder?.let { color ->
                    g2.color = color
                    g2.stroke = BasicStroke(1f)
                    g2.drawRoundRect(0, 0, (w - 1).coerceAtLeast(0), (h - 1).coerceAtLeast(0), arc, arc)
                }
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    companion object {
        private const val BASE_LEFT_PADDING = 8
        private const val TREE_INDENT_STEP = 20
    }
}
