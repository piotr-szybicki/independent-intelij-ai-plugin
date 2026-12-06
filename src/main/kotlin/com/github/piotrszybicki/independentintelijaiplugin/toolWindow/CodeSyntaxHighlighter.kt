package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.intellij.lang.Language
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.fileTypes.UnknownFileType
import java.awt.Color
import java.awt.Font

internal object CodeSyntaxHighlighter {
    fun highlight(
        code: String,
        language: String,
    ): String {
        if (code.isEmpty()) return ""
        val normalized =
            language
                .trim()
                .substringBefore(' ')
                .trimStart('.')
                .lowercase()
        if (normalized.isEmpty() || ApplicationManager.getApplication() == null) return escape(code)
        return runCatching {
            val scheme = EditorColorsManager.getInstance().globalScheme
            val highlighter = resolveHighlighter(normalized) ?: return escape(code)
            tokenizeToHtml(code, highlighter, scheme)
        }.getOrElse { escape(code) }
    }

    fun highlightToolDetails(details: String): String {
        if (!details.startsWith("{")) return escape(details)
        val boundary =
            details.indexOf("\n}\n\n").let {
                when {
                    it >= 0 -> it + 2
                    details.trimEnd().endsWith("}") -> details.length
                    else -> -1
                }
            }
        if (boundary <= 0) return escape(details)
        return highlight(details.substring(0, boundary), "json") + escape(details.substring(boundary))
    }

    private fun tokenizeToHtml(
        code: String,
        highlighter: SyntaxHighlighter,
        scheme: EditorColorsScheme,
    ): String {
        val lexer = highlighter.highlightingLexer
        lexer.start(code)
        val defaultFg = scheme.defaultForeground
        val out = StringBuilder(code.length + 64)
        val pending = StringBuilder()
        var activeCss = ""
        var cursor = 0

        fun flush() {
            if (pending.isEmpty()) return
            val escaped = escape(pending.toString())
            pending.setLength(0)
            if (activeCss.isEmpty()) {
                out.append(escaped)
            } else {
                out.append("<span style=\"$activeCss\">$escaped</span>")
            }
        }

        fun emit(
            slice: String,
            css: String,
        ) {
            if (slice.isEmpty()) return
            if (css != activeCss) {
                flush()
                activeCss = css
            }
            pending.append(slice)
        }

        while (true) {
            val tokenType = lexer.tokenType ?: break
            val start = lexer.tokenStart
            val end = lexer.tokenEnd
            if (end <= start) break
            if (start > cursor) emit(code.substring(cursor, start), "")
            emit(code.substring(start, end), tokenCss(highlighter.getTokenHighlights(tokenType), scheme, defaultFg))
            cursor = end
            lexer.advance()
        }
        if (cursor < code.length) emit(code.substring(cursor), "")
        flush()
        return out.toString()
    }

    private fun resolveHighlighter(language: String): SyntaxHighlighter? {
        val candidate = ALIASES[language] ?: language
        val byLanguage =
            Language
                .getRegisteredLanguages()
                .firstOrNull { lang ->
                    lang !== Language.ANY &&
                        !lang.id.equals("TEXT", ignoreCase = true) &&
                        (
                            lang.id.equals(candidate, ignoreCase = true) ||
                                lang.displayName.equals(candidate, ignoreCase = true)
                        )
                }?.let { SyntaxHighlighterFactory.getSyntaxHighlighter(it, null, null) }
                ?.takeUnless(::isPlain)
        if (byLanguage != null) return byLanguage

        val fileType = FileTypeManager.getInstance().getFileTypeByExtension(language)
        val isPlainFile =
            fileType === UnknownFileType.INSTANCE ||
                fileType.name.equals("PLAIN_TEXT", ignoreCase = true) ||
                (fileType as? LanguageFileType)?.language?.id?.equals("TEXT", ignoreCase = true) == true
        if (isPlainFile) return null
        return SyntaxHighlighterFactory.getSyntaxHighlighter(fileType, null, null)?.takeUnless(::isPlain)
    }

    private fun isPlain(highlighter: SyntaxHighlighter): Boolean =
        highlighter.javaClass.simpleName == "PlainSyntaxHighlighter"

    private fun tokenCss(
        keys: Array<TextAttributesKey>,
        scheme: EditorColorsScheme,
        defaultFg: Color,
    ): String {
        var merged: TextAttributes? = null
        for (key in keys) {
            val attrs = scheme.getAttributes(key) ?: continue
            merged = if (merged == null) attrs else TextAttributes.merge(merged, attrs)
        }
        val attrs = merged ?: return ""
        val fg = attrs.foregroundColor?.takeIf { it.rgb != defaultFg.rgb }
        val bold = (attrs.fontType and Font.BOLD) != 0
        val italic = (attrs.fontType and Font.ITALIC) != 0
        if (fg == null && !bold && !italic) return ""
        return buildString {
            fg?.let { append("color: ${ChatColors.hex(it)};") }
            if (bold) append(" font-weight: bold;")
            if (italic) append(" font-style: italic;")
        }.trim()
    }

    private fun escape(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private val ALIASES =
        mapOf(
            "kt" to "kotlin",
            "kts" to "kotlin",
            "sh" to "Shell Script",
            "bash" to "Shell Script",
            "zsh" to "Shell Script",
            "shell" to "Shell Script",
            "yml" to "yaml",
            "py" to "Python",
            "js" to "JavaScript",
            "ts" to "TypeScript",
            "md" to "Markdown",
            "rb" to "ruby",
            "rs" to "Rust",
            "cs" to "C#",
            "csharp" to "C#",
            "c++" to "ObjectiveC",
            "cpp" to "ObjectiveC",
        )
}
