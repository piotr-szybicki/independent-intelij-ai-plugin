package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.ui.requireComponent
import com.github.piotrszybicki.independentintelijaiplugin.ui.runOnEdt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JTextArea

class LiveConsolePanelTest {
    @Test
    fun `streams output and stop button invokes kill callback once`() =
        runOnEdt {
            var stopCalls = 0
            var copied: String? = null
            val panel = LiveConsolePanel(pid = 4242L, onStop = { stopCalls++ }, onCopy = { copied = it })
            val log = panel.requireComponent<JTextArea>("shell.log")
            val copy = panel.requireComponent<JButton>("shell.copy")
            val stop = panel.requireComponent<JButton>("shell.stop")
            val status = panel.requireComponent<JLabel>("shell.status")

            panel.appendOutput("line 1\n")
            panel.appendOutput("line 2\n")
            assertEquals("line 1\nline 2\n", log.text)
            assertTrue(stop.isEnabled)

            copy.doClick()
            assertEquals("line 1\nline 2\n", copied)

            stop.doClick()
            stop.doClick()
            assertEquals(1, stopCalls)
            assertFalse(stop.isEnabled)
            assertTrue(status.text.contains("Stopping"))

            panel.finish()
            assertFalse(stop.isVisible)
            assertTrue(copy.isVisible)
            assertEquals("PID 4242 • Stopped", status.text)
        }

    @Test
    fun `finish without stop marks process as finished`() =
        runOnEdt {
            val panel = LiveConsolePanel(pid = 100L, onStop = {})
            val stop = panel.requireComponent<JButton>("shell.stop")
            val status = panel.requireComponent<JLabel>("shell.status")

            panel.finish()
            assertFalse(stop.isVisible)
            assertEquals("PID 100 • Finished", status.text)
        }
}
