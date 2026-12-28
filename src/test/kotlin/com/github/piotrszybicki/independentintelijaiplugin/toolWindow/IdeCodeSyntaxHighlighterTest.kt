package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Color
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.text.GlyphView
import javax.swing.text.View
import javax.swing.text.html.HTMLDocument

class IdeCodeSyntaxHighlighterTest : BasePlatformTestCase() {
    fun testBundledLanguagesProduceSyntaxSpansAndUnsupportedStayPlain() {
        val javaHtml = CodeSyntaxHighlighter.highlight("public class Demo { String s = \"<ok>\"; }", "java")
        assertTrue(javaHtml.contains("<span style=\""))
        assertTrue(javaHtml.contains("&lt;ok&gt;"))

        val xmlHtml = CodeSyntaxHighlighter.highlight("<plugin id=\"demo\"><!-- ok --></plugin>", "xml")
        assertTrue(xmlHtml.contains("<span style=\""))
        assertTrue(xmlHtml.contains("&lt;!-- ok --&gt;"))

        val plainHtml = CodeSyntaxHighlighter.highlight("plain <output>", "unsupported_lang_xyz")
        assertEquals("plain &lt;output&gt;", plainHtml)
    }

    fun testHtmlTextPaneAppliesDistinctColorsToSyntaxTokensInlineCodeAndBlockquotes() {
        val markdown =
            """
            Use `inlineCall` here.

            > Quoted note

            ```java
            // comment
            class Demo { String text = "hello"; }
            ```
            """.trimIndent()
        val pane = HtmlTextPane(allowHorizontalOverflow = true)
        pane.setHtml(ShellCommandBlocks(markdown).html)
        pane.applyWidth(600)
        pane.size = pane.preferredSize

        val doc = pane.document as HTMLDocument
        val text = doc.getText(0, doc.length)
        val root = pane.getUI().getRootView(pane)
        val proseColor = paintedForegroundAt(root, text.indexOf("Use "))
        val inlineCodeColor = paintedForegroundAt(root, text.indexOf("inlineCall"))
        val quoteColor = paintedForegroundAt(root, text.indexOf("Quoted"))
        val commentColor = paintedForegroundAt(root, text.indexOf("// comment"))
        val keywordColor = paintedForegroundAt(root, text.indexOf("class"))
        val stringColor = paintedForegroundAt(root, text.indexOf("\"hello\""))

        assertFalse(proseColor == inlineCodeColor)
        assertFalse(proseColor == quoteColor)
        assertFalse(proseColor == keywordColor)
        assertFalse(keywordColor == stringColor)
        assertFalse(keywordColor == commentColor)
    }

    fun testLanguageBadgeAndColorSchemeChangeRefresh() {
        val row = AssistantRow("```java\nclass Main {}\n```\n\n```\nplain\n```")
        val card = row.components.single() as java.awt.Container
        val scroll = card.components.single() as JScrollPane
        val body = scroll.viewport.view as HtmlTextPane
        row.applyAvailableWidth(500)
        row.setSize(500, row.preferredSize.height)
        row.doLayout()
        card.doLayout()
        scroll.doLayout()
        scroll.viewport.doLayout()
        body.doLayout()

        val badge = body.components.filterIsInstance<JLabel>().single()
        val copyButton = body.components.filterIsInstance<JButton>().first()
        assertEquals("java", badge.text)
        assertTrue(badge.bounds.maxX < copyButton.bounds.minX)

        var renderCount = 0
        val host =
            object : JPanel() {
                override fun isDisplayable(): Boolean = true
            }
        val pane = HtmlTextPane()
        pane.setHtml {
            renderCount++
            MarkdownRenderer.toHtml("```java\nclass Main {}\n```")
        }
        host.add(pane)
        pane.addNotify()
        try {
            val before = renderCount
            ApplicationManager
                .getApplication()
                .messageBus
                .syncPublisher(EditorColorsManager.TOPIC)
                .globalSchemeChange(EditorColorsManager.getInstance().globalScheme)
            assertTrue(renderCount > before)
        } finally {
            pane.removeNotify()
        }
    }

    private fun paintedForegroundAt(
        view: View,
        offset: Int,
    ): Color {
        if (view is GlyphView && offset in view.startOffset until view.endOffset) {
            return view.foreground
        }
        for (i in 0 until view.viewCount) {
            val child = view.getView(i)
            if (offset in child.startOffset until child.endOffset) {
                return paintedForegroundAt(child, offset)
            }
        }
        error("No GlyphView found at offset $offset")
    }
}
