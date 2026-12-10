package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTextArea

internal class LiveConsolePanel(
    private val pid: Long,
    onStop: () -> Unit,
    onCopy: (String) -> Unit = { CopyPasteManager.getInstance().setContents(StringSelection(it)) },
) : JPanel(BorderLayout(0, JBUI.scale(4))),
    LiveConsoleHandle {
    companion object {
        private const val MAX_HEIGHT_DP = 140
        private const val MAX_BUFFER_CHARS = 50_000
    }

    private var stoppedByUser = false
    private var finished = false

    private val statusLabel =
        JBLabel("PID $pid • Running").apply {
            name = "shell.status"
            font = JBFont.small()
            foreground = ChatColors.muted
        }

    private val stopButton =
        JButton("Stop", AllIcons.Actions.Suspend).apply {
            name = "shell.stop"
            font = JBFont.small()
            toolTipText = "Send kill signal to process"
            getAccessibleContext().accessibleName = "Stop process"
            addActionListener {
                if (!finished && !stoppedByUser) {
                    stoppedByUser = true
                    isEnabled = false
                    text = "Stopping..."
                    statusLabel.text = "PID $pid • Stopping..."
                    onStop()
                }
            }
        }

    private val logArea =
        JTextArea().apply {
            name = "shell.log"
            isEditable = false
            lineWrap = true
            wrapStyleWord = false
            font = Font(Font.MONOSPACED, Font.PLAIN, JBFont.small().size)
            background = ChatColors.codeBackground
            foreground = ChatColors.foreground
            border = JBUI.Borders.empty(JBUI.scale(6))
            getAccessibleContext().accessibleName = "Live console output"
        }

    private val copyButton =
        CodeActionButton(AllIcons.Actions.Copy, "Copy output", "Copied") {
            onCopy(logArea.text)
        }.apply {
            name = "shell.copy"
            val size = JBUI.scale(22)
            preferredSize = Dimension(size, size)
            minimumSize = Dimension(size, size)
            maximumSize = Dimension(size, size)
        }

    private val scrollPane =
        CappedScrollPane(logArea, MAX_HEIGHT_DP).apply {
            border = JBUI.Borders.customLine(ChatColors.cardBorder)
            background = ChatColors.codeBackground
            viewport.background = ChatColors.codeBackground
        }

    init {
        isOpaque = false
        border = JBUI.Borders.emptyTop(JBUI.scale(4))

        val actions =
            JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                isOpaque = false
                add(copyButton)
                add(stopButton)
            }

        val header =
            JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(statusLabel, BorderLayout.WEST)
                add(actions, BorderLayout.EAST)
            }

        add(header, BorderLayout.NORTH)
        add(scrollPane, BorderLayout.CENTER)
    }

    override fun appendOutput(text: String) {
        if (text.isEmpty()) return
        logArea.append(text)
        val overflow = logArea.document.length - MAX_BUFFER_CHARS
        if (overflow > 0) {
            runCatching { logArea.document.remove(0, overflow) }
        }
        logArea.caretPosition = logArea.document.length
    }

    override fun finish() {
        if (finished) return
        finished = true
        stopButton.isEnabled = false
        stopButton.isVisible = false
        statusLabel.text = if (stoppedByUser) "PID $pid • Stopped" else "PID $pid • Finished"
        revalidate()
        repaint()
    }
}
