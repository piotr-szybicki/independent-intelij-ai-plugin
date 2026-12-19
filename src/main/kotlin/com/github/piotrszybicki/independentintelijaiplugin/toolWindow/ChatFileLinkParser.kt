package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

internal object ChatFileLinkParser {
    private const val REF_SCHEME = "aicodingagent-ref:"
    private const val RANGE_SEP = "(?:[-\\u2013\\u2014\\u2212]|\\.\\.)"
    private val DISALLOWED_CHARS = setOf('(', ')', '[', ']', '{', '}', '<', '>', '"', '\'', ';', ',', '=', '`')
    val ALLOWED_PRECEDING = setOf(' ', '\t', '\n', '\r', '(', '[', '"', '\'', '—', '–', '-', ',', ';')
    private val PAREN_LINE_SUFFIX = Regex("\\s+\\(lines?\\s+(\\d+)(?:$RANGE_SEP(\\d+))?\\)$")
    private val ANCHOR_SUFFIX = Regex("#L(\\d+)(?:C(\\d+)|${RANGE_SEP}L?(\\d+))?$")
    private val COLON_SUFFIX = Regex(":L?(\\d+)(?::(\\d+)|${RANGE_SEP}L?(\\d+))?$")
    val PLAIN_TEXT_REF =
        Regex(
            "(?:[A-Za-z]:[\\\\/])?[A-Za-z0-9_./\\\\-]+\\.[A-Za-z][A-Za-z0-9]{0,9}" +
                "(?::L?\\d+(?::\\d+|${RANGE_SEP}L?\\d+)?|#L\\d+(?:C\\d+|${RANGE_SEP}L?\\d+)?)",
        )

    private val KNOWN_EXTENSIONS =
        """
        kt kts java groovy gradle scala py pyi ipynb js mjs cjs jsx ts mts cts tsx vue svelte
        json jsonc yaml yml toml xml html htm css scss sass sql sh bash zsh ps1 bat cmd md txt
        csv ini cfg conf properties go rs c h cpp hpp cc cxx cs rb php swift
        """.trimIndent().split(Regex("\\s+")).toSet()

    fun parseReference(
        raw: String,
        allowBareFile: Boolean,
    ): ChatFileLinks.Target? {
        if (raw.isEmpty() || raw.contains("://")) return null
        parseParenReference(raw)?.let { return it }
        if (raw.any { it.isWhitespace() || it in DISALLOWED_CHARS }) return null
        parseLineColReference(raw, ANCHOR_SUFFIX, minPrefixLen = 1)?.let { return it }
        parseLineColReference(raw, COLON_SUFFIX, minPrefixLen = 2)?.let { return it }
        if (!allowBareFile) return null
        return raw.takeIf { hasValidExtension(it, requireKnown = true) }?.let { ChatFileLinks.Target(it) }
    }

    private fun parseParenReference(raw: String): ChatFileLinks.Target? {
        val parenMatch = PAREN_LINE_SUFFIX.find(raw) ?: return null
        val path = raw.substring(0, parenMatch.range.first)
        if (path.any { it.isWhitespace() || it in DISALLOWED_CHARS }) return null
        val line = parenMatch.groupValues[1].toIntOrNull()
        val endLine = parenMatch.groupValues[2].toIntOrNull()
        return path.takeIf { hasValidExtension(it, requireKnown = false) }?.let {
            ChatFileLinks.Target(it, line, endLine)
        }
    }

    private fun parseLineColReference(
        raw: String,
        pattern: Regex,
        minPrefixLen: Int,
    ): ChatFileLinks.Target? {
        val match = pattern.find(raw) ?: return null
        if (match.range.first < minPrefixLen) return null
        val path = raw.substring(0, match.range.first)
        val line = match.groupValues[1].toIntOrNull()
        val col = match.groupValues[2].toIntOrNull()
        val endLine = match.groupValues[3].toIntOrNull()
        return path.takeIf { hasValidExtension(it, requireKnown = false) }?.let {
            ChatFileLinks.Target(it, line = line, endLine = endLine, column = col)
        }
    }

    fun encodeHref(target: ChatFileLinks.Target): String {
        val payload = "${target.path}\n${target.line ?: ""}\n${target.endLine ?: ""}\n${target.column ?: ""}"
        val encoded =
            Base64
                .getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.toByteArray(StandardCharsets.UTF_8))
        return REF_SCHEME + encoded
    }

    fun decodeHref(href: String): ChatFileLinks.Target? {
        if (href.startsWith(REF_SCHEME)) {
            val raw =
                runCatching {
                    String(Base64.getUrlDecoder().decode(href.removePrefix(REF_SCHEME)), StandardCharsets.UTF_8)
                }.getOrNull() ?: return null
            val parts = raw.split('\n')
            val path = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
            return ChatFileLinks.Target(
                path = path,
                line = parts.getOrNull(1)?.toIntOrNull(),
                endLine = parts.getOrNull(2)?.toIntOrNull(),
                column = parts.getOrNull(3)?.toIntOrNull(),
            )
        }
        val normalized =
            if (href.startsWith("file:")) {
                val fragment = href.substringAfter('#', "")
                val withoutFragment = href.substringBefore('#')
                val filePath = runCatching { File(URI(withoutFragment)).path }.getOrNull() ?: return null
                if (fragment.isEmpty()) filePath else "$filePath#$fragment"
            } else {
                runCatching { URLDecoder.decode(href, StandardCharsets.UTF_8) }.getOrDefault(href)
            }
        return parseReference(normalized, allowBareFile = true)
            ?: normalized.takeIf { it.contains('/') || it.contains('\\') }?.let { ChatFileLinks.Target(it) }
    }

    private fun hasValidExtension(
        path: String,
        requireKnown: Boolean,
    ): Boolean {
        val fileName = path.replace('\\', '/').substringAfterLast('/')
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.lastIndex) return false
        val ext = fileName.substring(dot + 1).lowercase()
        if (!ext[0].isLetter() || ext.any { !it.isLetterOrDigit() }) return false
        return if (requireKnown) ext in KNOWN_EXTENSIONS else ext.length in 1..10
    }
}
