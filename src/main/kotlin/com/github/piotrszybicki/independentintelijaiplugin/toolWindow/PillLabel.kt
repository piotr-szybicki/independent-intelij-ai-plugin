package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.BorderFactory

internal class PillLabel : JBLabel() {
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
