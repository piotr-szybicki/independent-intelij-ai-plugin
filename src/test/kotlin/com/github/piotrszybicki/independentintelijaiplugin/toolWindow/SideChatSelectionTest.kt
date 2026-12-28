package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import org.junit.Assert.assertEquals
import org.junit.Test
import javax.swing.JMenuItem
import javax.swing.SwingUtilities

class SideChatSelectionTest {
    @Test
    fun `selected assistant text is passed to the side chat action`() {
        SwingUtilities.invokeAndWait {
            var selection: String? = null
            val row = AssistantRow("A short answer", onSideChat = { selection = it })
            val scroll =
                (row.components.single() as java.awt.Container).components.single() as javax.swing.JScrollPane
            val body = scroll.viewport.view as HtmlTextPane
            val content = body.document.getText(0, body.document.length)
            val start = content.indexOf("short")
            body.select(start, start + "short".length)
            val item =
                body.componentPopupMenu.components
                    .filterIsInstance<JMenuItem>()
                    .first { it.text == "Ask in Side Chat" }
            item.doClick()
            assertEquals("short", selection)
        }
    }
}
