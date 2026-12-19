package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.xdebugger.frame.presentation.XValuePresentation

internal object XValueTextCollector {
    fun render(presentation: XValuePresentation): String {
        val text = StringBuilder()
        presentation.renderValue(
            object : XValuePresentation.XValueTextRenderer {
                override fun renderValue(value: String) {
                    text.append(value)
                }

                override fun renderStringValue(value: String) {
                    text.append('"').append(value).append('"')
                }

                override fun renderNumericValue(value: String) {
                    text.append(value)
                }

                override fun renderKeywordValue(value: String) {
                    text.append(value)
                }

                override fun renderValue(
                    value: String,
                    key: TextAttributesKey,
                ) {
                    text.append(value)
                }

                override fun renderStringValue(
                    value: String,
                    additionalSpecialCharsToHighlight: String?,
                    maxLength: Int,
                ) {
                    text.append('"').append(value).append('"')
                }

                override fun renderComment(comment: String) {
                    text.append(comment)
                }

                override fun renderSpecialSymbol(symbol: String) {
                    text.append(symbol)
                }

                override fun renderError(error: String) {
                    text.append("<error: ").append(error).append('>')
                }
            },
        )
        return text.toString()
    }
}
