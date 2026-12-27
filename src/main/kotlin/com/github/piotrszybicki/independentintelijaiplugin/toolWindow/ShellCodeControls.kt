package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.components.JBLabel
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.Rectangle
import java.awt.Shape
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.SwingConstants
import javax.swing.text.Document
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.View
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLDocument

internal class ShellCodeControls(
    private val pane: HtmlTextPane,
    commands: List<ShellCommandBlocks.CodeBlock>,
    onCopy: (String) -> Unit,
    onPaste: (String) -> Unit,
) {
    private val badges: List<JLabel?> =
        commands.map { block ->
            block.language.takeIf { it.isNotEmpty() }?.let(::languageBadge)
        }

    private val buttons =
        commands.map { block ->
            buildList {
                add(button(AllIcons.Actions.Copy, "Copy code") { onCopy(block.content) })
                if (block.shell) {
                    add(
                        button(
                            IconUtil.scale(IconLoader.getIcon("/icons/terminal-code.png", javaClass), null, 0.25f),
                            "Paste to terminal",
                        ) { onPaste(block.content) },
                    )
                }
            }
        }

    private var cachedDocument: Document? = null
    private var cachedWidth = -1
    private var cachedHeight = -1
    private var cachedTopMargin: Int? = null
    private var cachedBlocks: Map<Int, Rectangle> = emptyMap()

    init {
        pane.layout = null
        badges.filterNotNull().forEach(pane::add)
        buttons.flatten().forEach(pane::add)
    }

    fun layout() {
        if (buttons.isEmpty() || pane.width <= 0) return
        val blocks = resolveBlocks()
        val size = JBUI.scale(24)
        val gap = JBUI.scale(4)
        buttons.forEachIndexed { index, controls ->
            val block = blocks[index]
            val badge = badges[index]
            controls.forEach { it.isVisible = block != null }
            if (block != null) {
                val right = minOf(block.x + block.width, pane.visibleRect.maxX.toInt()) - JBUI.scale(6)
                val buttonsLeft = right - controls.size * size - (controls.size - 1) * gap
                controls.forEachIndexed { position, button ->
                    button.setBounds(buttonsLeft + position * (size + gap), block.y - size / 2, size, size)
                }
                if (badge != null) {
                    val pref = badge.preferredSize
                    val badgeHeight = maxOf(pref.height, JBUI.scale(18))
                    val badgeLeft = maxOf(block.x, pane.visibleRect.x) + JBUI.scale(6)
                    val fits = badgeLeft + pref.width + gap <= buttonsLeft
                    badge.isVisible = fits
                    if (fits) {
                        badge.setBounds(badgeLeft, block.y - badgeHeight / 2, pref.width, badgeHeight)
                    }
                }
            } else {
                badge?.isVisible = false
            }
        }
    }

    private fun resolveBlocks(): Map<Int, Rectangle> {
        val doc = pane.document
        if (cachedDocument === doc && cachedWidth == pane.width && cachedHeight == pane.height) {
            return cachedBlocks
        }
        if (cachedDocument !== doc) {
            cachedTopMargin = null
        }
        val root = pane.getUI().getRootView(pane)
        root.setSize(pane.width.toFloat(), pane.height.toFloat())
        val blocks = mutableMapOf<Int, Rectangle>()
        locate(root, Rectangle(0, 0, pane.width, pane.height), blocks)
        cachedDocument = doc
        cachedWidth = pane.width
        cachedHeight = pane.height
        cachedBlocks = blocks
        return blocks
    }

    private fun computeTopMargin(view: View): Int {
        val sheet = (pane.document as HTMLDocument).styleSheet
        // The view allocation includes outer margins; its painted box starts inside them.
        val withoutMargins = SimpleAttributeSet(view.attributes)
        withoutMargins.addAttributes(sheet.getDeclaration("margin: 0;"))
        val fullInset = sheet.getBoxPainter(view.attributes).getInset(SwingConstants.TOP, view)
        val innerInset = sheet.getBoxPainter(withoutMargins).getInset(SwingConstants.TOP, view)
        return (fullInset - innerInset).toInt()
    }

    private fun locate(
        view: View,
        allocation: Shape,
        blocks: MutableMap<Int, Rectangle>,
    ) {
        val id =
            view.element.attributes
                .getAttribute(HTML.Attribute.ID)
                ?.toString()
                .orEmpty()
        if (view.element.name == "pre" && id.startsWith("shell-command-")) {
            val topMargin = cachedTopMargin ?: computeTopMargin(view).also { cachedTopMargin = it }
            val border = allocation.bounds.apply { y += topMargin }
            id.removePrefix("shell-command-").toIntOrNull()?.let { blocks.putIfAbsent(it, border) }
            return
        }
        for (index in 0 until view.viewCount) {
            val child = view.getChildAllocation(index, allocation) ?: continue
            locate(view.getView(index), child, blocks)
        }
    }

    private fun languageBadge(language: String): JLabel =
        object : JBLabel(language) {
            init {
                isOpaque = true
                styleBadge()
            }

            override fun updateUI() {
                super.updateUI()
                styleBadge()
            }

            private fun styleBadge() {
                font = JBFont.small()
                foreground = ChatColors.muted
                background = ChatColors.codeBackground
                border =
                    BorderFactory.createCompoundBorder(
                        JBUI.Borders.customLine(ChatColors.aiBubbleBorder),
                        JBUI.Borders.empty(1, 6),
                    )
            }
        }

    private fun button(
        icon: Icon,
        tooltip: String,
        action: () -> Unit,
    ): JButton = CodeActionButton(icon, tooltip, action = action)
}
