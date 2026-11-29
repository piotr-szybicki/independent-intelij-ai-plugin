package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.ui.requireComponent
import com.github.piotrszybicki.independentintelijaiplugin.ui.runOnEdt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTextField

class QuestionRowTest {
    @Test
    fun `selecting a choice settles the question`() =
        runOnEdt {
            var answer: String? = null
            val row = QuestionRow("Which?", listOf("One", "Two"), { answer = it })
            row.requireComponent<JButton>("question.choice.1").doClick()
            assertEquals("Two", answer)
            assertFalse(row.requireComponent<JPanel>("question.controls").isVisible)
            assertTrue(row.toMarkdown().contains("Answered: Two"))
        }

    @Test
    fun `custom answer is trimmed and blank answers are not submitted`() =
        runOnEdt {
            var answer: String? = null
            val row = QuestionRow("Which?", listOf("One"), { answer = it })
            val input = row.requireComponent<JTextField>("question.customAnswer")
            val send = row.requireComponent<JButton>("question.send")
            send.doClick()
            assertEquals(null, answer)
            input.text = "  My answer  "
            send.doClick()
            assertEquals("My answer", answer)
        }

    @Test
    fun `restored questions show the answer without active controls`() =
        runOnEdt {
            val row = QuestionRow("Which?", listOf("One"), null, "One")
            assertFalse(row.requireComponent<JPanel>("question.controls").isVisible)
            assertTrue(row.toMarkdown().contains("Answered: One"))
        }
}
