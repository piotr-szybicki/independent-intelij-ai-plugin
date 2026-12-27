package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.HTMLEditorKitBuilder
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import java.awt.Font
import javax.swing.JEditorPane
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener
import javax.swing.text.View
import javax.swing.text.html.StyleSheet

internal fun chatCodeFontName(): String {
    val colors =
        ApplicationManager.getApplication()?.getServiceIfCreated(EditorColorsManager::class.java)
            ?: return Font.MONOSPACED
    return colors.globalScheme.editorFontName
}

internal class HtmlTextPane(
    private val allowHorizontalOverflow: Boolean = false,
) : JEditorPane("text/html", "") {
    private var initialized = false
    private var fixedWidth = -1
    private var cachedContentMinimumWidth = -1
    private var lastHtml: String? = null
    private var htmlProvider: (() -> String)? = null
    private var colorListenerDisposable: Disposable? = null
    var layoutControls: (() -> Unit)? = null

    override fun doLayout() {
        super.doLayout()
        layoutControls?.invoke()
    }

    init {
        isEditable = false
        isOpaque = false
        border = JBUI.Borders.empty()
        val kit = HTMLEditorKitBuilder().withWordWrapViewFactory().build()
        editorKit = kit
        putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
        font = JBFont.label()
        foreground = ChatColors.foreground
        addStyles(kit.styleSheet)
        initialized = true
    }

    override fun updateUI() {
        super.updateUI()
        if (!initialized) return
        refreshTheme()
    }

    override fun addNotify() {
        super.addNotify()
        subscribeColorChanges()
    }

    override fun removeNotify() {
        unsubscribeColorChanges()
        super.removeNotify()
    }

    private fun subscribeColorChanges() {
        if (colorListenerDisposable != null) return
        val app = ApplicationManager.getApplication() ?: return
        val disposable = Disposer.newDisposable("HtmlTextPaneColors")
        colorListenerDisposable = disposable
        app.messageBus.connect(disposable).subscribe(
            EditorColorsManager.TOPIC,
            EditorColorsListener { refreshTheme() },
        )
    }

    private fun unsubscribeColorChanges() {
        colorListenerDisposable?.let(Disposer::dispose)
        colorListenerDisposable = null
    }

    private fun refreshTheme() {
        val kit = HTMLEditorKitBuilder().withWordWrapViewFactory().build()
        addStyles(kit.styleSheet)
        val updatedHtml = htmlProvider?.invoke() ?: lastHtml
        lastHtml = updatedHtml
        editorKit = kit
        font = JBFont.label()
        foreground = ChatColors.foreground
        cachedContentMinimumWidth = -1
        if (updatedHtml != null) {
            text = "<html><body>$updatedHtml</body></html>"
        }
        reflow()
        repaint()
    }

    private fun addStyles(sheet: StyleSheet) {
        val codeFont = chatCodeFontName()
        val codeBackground = ChatColors.hex(ChatColors.codeBackground)
        val codeBorder = "1px solid ${ChatColors.hex(ChatColors.aiBubbleBorder)}"
        val headingColor = ChatColors.hex(ChatColors.heading)
        val quoteBorder = "${JBUI.scale(3)}px solid ${ChatColors.hex(ChatColors.quoteBorder)}"
        val quoteBg = ChatColors.hex(ChatColors.quoteBackground)
        val mutedColor = ChatColors.hex(ChatColors.muted)
        sheet.addRule("body { margin: 0; padding: 0; }")
        sheet.addRule("p { margin: 0 0 ${JBUI.scale(6)}px 0; }")
        sheet.addRule("ul, ol { margin: ${JBUI.scale(4)}px 0 ${JBUI.scale(6)}px ${JBUI.scale(18)}px; }")
        sheet.addRule("li { margin: ${JBUI.scale(2)}px 0; }")
        sheet.addRule("h1, h2, h3, h4 { color: $headingColor; margin: ${JBUI.scale(10)}px 0 ${JBUI.scale(4)}px 0; }")
        sheet.addRule("a { color: ${ChatColors.hex(ChatColors.accent)}; }")
        sheet.addRule(
            "blockquote { margin: ${JBUI.scale(6)}px 0; padding: ${JBUI.scale(4)}px ${JBUI.scale(10)}px; " +
                "border-left: $quoteBorder; background-color: $quoteBg; color: $mutedColor; }",
        )
        sheet.addRule("div.shell-code-wrapper { margin: ${JBUI.scale(14)}px 0 ${JBUI.scale(6)}px; }")
        sheet.addRule(
            "pre.shell-code-block { margin: 0; border: $codeBorder; " +
                "padding: ${JBUI.scale(14)}px ${JBUI.scale(7)}px ${JBUI.scale(7)}px; }",
        )
        sheet.addRule("code { font-family: $codeFont; background-color: $codeBackground; }")
        sheet.addRule(
            "pre { font-family: $codeFont; background-color: $codeBackground; " +
                "margin: ${JBUI.scale(6)}px 0; padding: ${JBUI.scale(7)}px; }",
        )
        sheet.addRule("table { margin: ${JBUI.scale(6)}px 0; border-spacing: 0; }")
        sheet.addRule("td, th { border: $codeBorder; padding: ${JBUI.scale(3)}px ${JBUI.scale(6)}px; }")
        sheet.addRule("th { background-color: $codeBackground; color: $headingColor; }")
    }

    fun setHtml(html: String) {
        htmlProvider = null
        lastHtml = html
        cachedContentMinimumWidth = -1
        text = "<html><body>$html</body></html>"
        reflow()
    }

    fun setHtml(
        initialHtml: String? = null,
        provider: () -> String,
    ) {
        htmlProvider = provider
        val resolved = initialHtml ?: provider()
        lastHtml = resolved
        cachedContentMinimumWidth = -1
        text = "<html><body>$resolved</body></html>"
        reflow()
    }

    fun applyWidth(width: Int) {
        if (width <= 0 || width == fixedWidth) return
        fixedWidth = width
        reflow()
    }

    private fun reflow() {
        if (fixedWidth > 0) setSize(fixedWidth, Short.MAX_VALUE.toInt())
        revalidate()
    }

    override fun getPreferredSize(): Dimension {
        val preferred = super.getPreferredSize()
        val width = if (allowHorizontalOverflow) maxOf(fixedWidth, contentMinimumWidth()) else fixedWidth
        return if (fixedWidth > 0) Dimension(width, preferred.height) else preferred
    }

    override fun getScrollableTracksViewportWidth(): Boolean =
        if (allowHorizontalOverflow) {
            maxOf(fixedWidth, contentMinimumWidth()) <= (parent?.width ?: 0)
        } else {
            super.getScrollableTracksViewportWidth()
        }

    private fun contentMinimumWidth(): Int {
        if (cachedContentMinimumWidth >= 0) return cachedContentMinimumWidth
        val measured =
            kotlin.math.ceil(getUI().getRootView(this).getMinimumSpan(View.X_AXIS).toDouble()).toInt() +
                insets.left + insets.right
        cachedContentMinimumWidth = measured
        return measured
    }

    override fun getMinimumSize(): Dimension =
        if (fixedWidth > 0) {
            Dimension(0, preferredSize.height)
        } else {
            super.getMinimumSize()
        }
}

internal fun HtmlTextPane.installSideChatMenu(onSideChat: (String) -> Unit) {
    val copy = JMenuItem("Copy")
    val sideChat = JMenuItem("Ask in Side Chat")
    val menu = JPopupMenu()
    copy.addActionListener { copy() }
    sideChat.addActionListener { selectedText?.takeIf { it.isNotBlank() }?.let(onSideChat) }
    menu.add(copy)
    menu.add(sideChat)
    menu.addPopupMenuListener(
        object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(e: PopupMenuEvent) {
                val hasSelection = !selectedText.isNullOrBlank()
                copy.isEnabled = hasSelection
                sideChat.isEnabled = hasSelection
            }

            override fun popupMenuWillBecomeInvisible(e: PopupMenuEvent) = Unit

            override fun popupMenuCanceled(e: PopupMenuEvent) = Unit
        },
    )
    componentPopupMenu = menu
}
