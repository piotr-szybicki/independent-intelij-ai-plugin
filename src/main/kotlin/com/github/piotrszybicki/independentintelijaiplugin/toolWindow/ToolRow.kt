package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.InplaceButton
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

internal class ToolRow(
    private val toolName: String,
    private val summary: String,
    private var details: String,
    status: ChatTranscript.ToolStatus,
    private var overTokenLimit: Boolean = false,
) : ChatRow(BorderLayout()),
    ChatTranscript.RunningTool {
    private val chevron = JBLabel(AllIcons.General.ChevronRight)

    private val statusIcon = JBLabel()

    private val detailPane =
        HtmlTextPane().apply {
            isVisible = false
            isFocusable = true
            cursor = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
        }

    private val copyButton =
        InplaceButton("Copy the output", AllIcons.Actions.Copy) {
            CopyPasteManager.getInstance().setContents(StringSelection(details))
        }.apply { isVisible = false }

    private var hovered = false
    private var expanded = false
    private var detailsLoaded = false
    private var availableWidth = -1

    private val approvalContainer =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            isVisible = false
        }

    private val liveConsoleContainer =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            isVisible = false
        }

    private var liveConsole: LiveConsolePanel? = null

    private val card =
        RoundedPanel(
            BorderLayout(0, JBUI.scale(2)),
            arc = { ChatMetrics.smallArc },
            fill = { if (hovered) ChatColors.cardHover else ChatColors.card },
            stroke = { if (overTokenLimit) ChatColors.error else ChatColors.cardBorder },
            strokeWidth = { if (overTokenLimit) JBUI.scale(2).toFloat() else 1f },
        ).apply {
            border = JBUI.Borders.empty(JBUI.scale(5), JBUI.scale(7))
        }

    init {
        setStatus(status)

        val header =
            JPanel(BorderLayout(JBUI.scale(5), 0)).apply {
                isOpaque = false
                add(
                    JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                        isOpaque = false
                        add(chevron, BorderLayout.WEST)
                        add(statusIcon, BorderLayout.EAST)
                    },
                    BorderLayout.WEST,
                )
                add(
                    JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                        isOpaque = false
                        add(
                            JBLabel(toolName).apply {
                                font = JBFont.small()
                                foreground = ChatColors.foreground
                            },
                            BorderLayout.WEST,
                        )
                        add(
                            JBLabel(summary).apply {
                                font = JBFont.small()
                                foreground = ChatColors.muted
                                toolTipText = summary.takeIf { it.isNotEmpty() }
                            },
                            BorderLayout.CENTER,
                        )
                    },
                    BorderLayout.CENTER,
                )
                add(copyButton, BorderLayout.EAST)
            }

        val southStack =
            JPanel(VerticalLayout(JBUI.scale(4), VerticalLayout.FILL)).apply {
                isOpaque = false
                add(approvalContainer)
                add(liveConsoleContainer)
            }

        card.add(header, BorderLayout.NORTH)
        card.add(detailPane, BorderLayout.CENTER)
        card.add(southStack, BorderLayout.SOUTH)
        add(card, BorderLayout.CENTER)

        val mouseListener =
            object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = toggle()

                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    card.repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = card.visibleRect.contains(SwingUtilities.convertPoint(e.component, e.point, card))
                    card.repaint()
                }
            }
        installRecursively(card, mouseListener)
        card.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }

    private fun installRecursively(
        component: JComponent,
        listener: MouseAdapter,
    ) {
        if (
            component === detailPane ||
            component === copyButton ||
            component === approvalContainer ||
            component === liveConsoleContainer
        ) {
            return
        }
        component.addMouseListener(listener)
        component.components.filterIsInstance<JComponent>().forEach { installRecursively(it, listener) }
    }

    override fun finish(
        details: String,
        status: ChatTranscript.ToolStatus,
        overTokenLimit: Boolean,
    ) {
        this.details = details
        this.overTokenLimit = overTokenLimit
        detailsLoaded = false
        liveConsole?.finish()
        if (expanded) loadDetails()
        setStatus(status)
        revalidate()
        repaint()
    }

    override fun attachApproval(panel: JComponent) {
        approvalContainer.removeAll()
        approvalContainer.add(panel, BorderLayout.CENTER)
        approvalContainer.isVisible = true
        revalidate()
        repaint()
    }

    override fun attachLiveConsole(
        pid: Long,
        onStop: () -> Unit,
    ): LiveConsoleHandle {
        val existing = liveConsole
        if (existing != null) return existing
        val panel = LiveConsolePanel(pid, onStop)
        liveConsole = panel
        liveConsoleContainer.removeAll()
        liveConsoleContainer.add(panel, BorderLayout.CENTER)
        liveConsoleContainer.isVisible = true
        revalidate()
        repaint()
        return panel
    }

    private fun setStatus(status: ChatTranscript.ToolStatus) {
        statusIcon.icon =
            when (status) {
                ChatTranscript.ToolStatus.RUNNING -> AnimatedIcon.Default.INSTANCE
                ChatTranscript.ToolStatus.DONE -> AllIcons.General.InspectionsOK
                ChatTranscript.ToolStatus.FAILED -> AllIcons.General.BalloonError
                ChatTranscript.ToolStatus.CANCELLED -> AllIcons.General.BalloonWarning
            }
        statusIcon.toolTipText =
            when (status) {
                ChatTranscript.ToolStatus.RUNNING -> "Running"
                ChatTranscript.ToolStatus.DONE -> "Finished"
                ChatTranscript.ToolStatus.FAILED -> "Failed — open the card for the error"
                ChatTranscript.ToolStatus.CANCELLED -> "Cancelled"
            }
    }

    private fun toggle() {
        expanded = !expanded
        chevron.icon = if (expanded) AllIcons.General.ChevronDown else AllIcons.General.ChevronRight
        if (expanded && !detailsLoaded) loadDetails()
        detailPane.isVisible = expanded
        copyButton.isVisible = expanded
        if (approvalContainer.componentCount > 0) approvalContainer.isVisible = expanded
        if (liveConsole != null) liveConsoleContainer.isVisible = expanded
        revalidate()
        repaint()
    }

    private fun loadDetails() {
        detailsLoaded = true
        detailPane.setHtml { "<pre>${CodeSyntaxHighlighter.highlightToolDetails(details)}</pre>" }
        if (availableWidth > 0) detailPane.applyWidth(detailWidth(availableWidth))
    }

    override fun applyAvailableWidth(width: Int) {
        availableWidth = width
        detailPane.applyWidth(detailWidth(width))
    }

    private fun detailWidth(width: Int) = width - 2 * JBUI.scale(7)

    override fun toMarkdown(): String {
        val what = summary.trim().replace('`', '\'')
        return if (what.isEmpty()) "> 🔧 `$toolName`" else "> 🔧 `$toolName` — $what"
    }
}
