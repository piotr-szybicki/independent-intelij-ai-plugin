package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTextField

internal class QuestionRow(
    private val question: String,
    answers: List<String>,
    private val onAnswer: ((String) -> Unit)?,
    savedAnswer: String? = null,
) : ChatRow(BorderLayout()) {
    private val body = HtmlTextPane()
    private val custom = JTextField().apply { name = "question.customAnswer" }
    private val controls =
        JPanel(VerticalLayout(JBUI.scale(6), VerticalLayout.FILL)).apply {
            name = "question.controls"
            isOpaque = false
        }
    private val result =
        JBLabel().apply {
            font = JBFont.small()
            foreground = ChatColors.muted
        }

    init {
        body.setHtml("<b>" + escape(question).replace("\n", "<br>") + "</b>")
        if (onAnswer != null) {
            answers.forEachIndexed { index, answer ->
                controls.add(
                    JButton(answer).apply {
                        name = "question.choice.$index"
                        addActionListener { submit(answer) }
                    },
                )
            }
            val send = JButton("Send").apply { name = "question.send" }
            val inputRow =
                JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(custom, BorderLayout.CENTER)
                    add(send, BorderLayout.EAST)
                }
            custom.putClientProperty("JTextField.placeholderText", "Or type your own answer")
            custom.addActionListener { submitCustom() }
            send.addActionListener { submitCustom() }
            controls.add(inputRow)
        }
        val stack =
            JPanel(VerticalLayout(JBUI.scale(10), VerticalLayout.FILL)).apply {
                isOpaque = false
                add(
                    JBLabel("QUESTION").apply {
                        font = JBFont.small().asBold()
                        foreground = ChatColors.accent
                    },
                )
                add(body)
                add(controls)
                add(result)
            }
        add(
            RoundedPanel(BorderLayout(), fill = { ChatColors.card }, stroke = { ChatColors.cardBorder }).apply {
                border = JBUI.Borders.empty(JBUI.scale(12))
                add(stack, BorderLayout.CENTER)
            },
            BorderLayout.CENTER,
        )
        if (onAnswer == null) settle(savedAnswer)
    }

    private fun submitCustom() {
        val value = custom.text.trim()
        if (value.isNotEmpty()) submit(value) else custom.requestFocusInWindow()
    }

    private fun submit(answer: String) {
        onAnswer?.invoke(answer)
        settle(answer)
    }

    fun settle(answer: String?) {
        controls.isVisible = false
        result.text = if (answer == null) "Question cancelled" else "Answered: $answer"
        revalidate()
        repaint()
    }

    override fun applyAvailableWidth(width: Int) {
        body.applyWidth((width - JBUI.scale(24)).coerceAtLeast(1))
    }

    override fun toMarkdown(): String = "**$question**\n\n${result.text}"

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
