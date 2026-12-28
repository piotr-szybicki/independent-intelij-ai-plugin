package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import javax.swing.JScrollPane
import javax.swing.event.HyperlinkEvent
import javax.swing.text.AttributeSet
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLDocument

class ChatFileLinksTest : BasePlatformTestCase() {
    fun testInlineCodeAndPlainTextFileReferencesRenderAsHyperlinks() {
        val inlineHtml =
            MarkdownRenderer.toHtml(
                "Token creation has an error — `create_token.py:20`\n`datetime` is imported as a module",
            )
        assertTrue(inlineHtml.contains("<a href=\"aicodingagent-ref:"))
        assertTrue(inlineHtml.contains("create_token.py:20</code></a>"))
        assertFalse(inlineHtml.contains(">datetime</code></a>"))

        val plainHtml = MarkdownRenderer.toHtml("Error at create_token.py:20 (not http://localhost:8080)")
        assertTrue(plainHtml.contains(">create_token.py:20</a>"))
        assertFalse(plainHtml.contains(">localhost:8080</a>"))
    }

    fun testClickingAssistantFileReferenceOpensNestedProjectFileAtExactLine() {
        val lines = (1..25).joinToString("\n") { "line_$it = $it" }
        val vf = myFixture.addFileToProject("auth/create_token.py", lines).virtualFile

        val row = AssistantRow("Token creation has an error — `create_token.py:20`", project = project)
        val scroll = (row.components.single() as java.awt.Container).components.single() as JScrollPane
        val body = scroll.viewport.view as HtmlTextPane
        val href = extractHrefAt(body, "create_token.py:20")

        body.fireHyperlinkUpdate(HyperlinkEvent(body, HyperlinkEvent.EventType.ACTIVATED, null, href))
        waitForEditor()

        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        assertNotNull(editor)
        assertEquals(vf, FileEditorManager.getInstance(project).selectedFiles.firstOrNull())
        assertEquals(19, editor!!.caretModel.logicalPosition.line)
    }

    fun testLineAndColumnNavigationMovesCaretToExactColumn() {
        val content = "class Demo {\n    int alpha = 1;\n    int beta = 2;\n}\n"
        myFixture.addFileToProject("pkg/Demo.java", content)

        val row = AssistantRow("Check `pkg/Demo.java:3:9`", project = project)
        val scroll = (row.components.single() as java.awt.Container).components.single() as JScrollPane
        val body = scroll.viewport.view as HtmlTextPane
        val href = extractHrefAt(body, "pkg/Demo.java:3:9")

        body.fireHyperlinkUpdate(HyperlinkEvent(body, HyperlinkEvent.EventType.ACTIVATED, null, href))
        waitForEditor()

        val editor = FileEditorManager.getInstance(project).selectedTextEditor!!
        assertEquals(2, editor.caretModel.logicalPosition.line)
        assertEquals(8, editor.caretModel.logicalPosition.column)
    }

    fun testEnDashMultiLineRangeLinksAndSelectsFullLineRangeFromStart() {
        val lines = (1..15).joinToString("\n") { "value_$it = $it" }
        myFixture.addFileToProject("auth/create_token.py", lines)

        val plainHtml = MarkdownRenderer.toHtml("See create_token.py:8–10 and authorize_tool.py:16")
        assertTrue(plainHtml.contains(">create_token.py:8–10</a>"))
        assertTrue(plainHtml.contains(">authorize_tool.py:16</a>"))

        val row = AssistantRow("Check `create_token.py:8–10`", project = project)
        val scroll = (row.components.single() as java.awt.Container).components.single() as JScrollPane
        val body = scroll.viewport.view as HtmlTextPane
        val href = extractHrefAt(body, "create_token.py:8–10")

        body.fireHyperlinkUpdate(HyperlinkEvent(body, HyperlinkEvent.EventType.ACTIVATED, null, href))
        waitForEditor()

        val editor = FileEditorManager.getInstance(project).selectedTextEditor!!
        val doc = editor.document
        assertEquals(7, editor.caretModel.logicalPosition.line)
        assertEquals(0, editor.caretModel.logicalPosition.column)
        assertEquals(doc.getLineStartOffset(7), editor.selectionModel.selectionStart)
        assertEquals(doc.getLineEndOffset(9), editor.selectionModel.selectionEnd)
        assertEquals("value_8 = 8\nvalue_9 = 9\nvalue_10 = 10", editor.selectionModel.selectedText)
    }

    private fun extractHrefAt(
        pane: HtmlTextPane,
        needle: String,
    ): String {
        val doc = pane.document as HTMLDocument
        val text = doc.getText(0, doc.length)
        val offset = text.indexOf(needle)
        assertTrue("Expected '$needle' in rendered document", offset >= 0)
        val anchor = doc.getCharacterElement(offset).attributes.getAttribute(HTML.Tag.A) as? AttributeSet
        assertNotNull("Expected anchor attribute on '$needle'", anchor)
        return anchor!!.getAttribute(HTML.Attribute.HREF).toString()
    }

    private fun waitForEditor() {
        val manager = FileEditorManager.getInstance(project)
        val deadline = System.currentTimeMillis() + 5_000
        while (manager.selectedTextEditor == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            UIUtil.dispatchAllInvocationEvents()
        }
        UIUtil.dispatchAllInvocationEvents()
    }
}
