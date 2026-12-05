package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.tools.ChatWorkingDirectory
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.swing.JComponent
import javax.swing.event.HyperlinkEvent

internal object ChatFileLinks {
    data class Target(
        val path: String,
        val line: Int? = null,
        val endLine: Int? = null,
        val column: Int? = null,
    )

    fun install(
        pane: HtmlTextPane,
        project: Project?,
    ) {
        pane.addHyperlinkListener { event ->
            if (event.eventType != HyperlinkEvent.EventType.ACTIVATED) return@addHyperlinkListener
            val href = event.description?.trim().orEmpty()
            if (href.isEmpty()) return@addHyperlinkListener
            when {
                href.startsWith("http://") || href.startsWith("https://") || href.startsWith("mailto:") ->
                    BrowserUtil.browse(href)

                project != null && AttachmentFileLink.isFileLink(href) ->
                    AttachmentFileLink.open(project, href)

                project != null ->
                    navigate(project, href, pane)
            }
        }
    }

    fun renderInlineCode(
        literal: String,
        insideLink: Boolean,
    ): String {
        val bg = ChatColors.hex(ChatColors.inlineCodeBackground)
        val escaped = escapeHtml(literal)
        val target = if (insideLink) null else parseReference(literal.trim(), allowBareFile = true)
        if (target == null) {
            val fg = ChatColors.hex(ChatColors.inlineCodeForeground)
            return "<code style=\"background-color: $bg; color: $fg;\">$escaped</code>"
        }
        val fg = ChatColors.hex(ChatColors.accent)
        val href = encodeHref(target)
        return "<a href=\"$href\"><code style=\"background-color: $bg; color: $fg;\">$escaped</code></a>"
    }

    fun renderPlainText(
        literal: String,
        insideLink: Boolean,
    ): String {
        if (insideLink || (!literal.contains(':') && !literal.contains("#L"))) {
            return escapeHtml(literal)
        }
        val out = StringBuilder(literal.length + 32)
        var cursor = 0
        for (match in PLAIN_TEXT_REF.findAll(literal)) {
            val start = match.range.first
            val end = match.range.last + 1
            val validBoundary = start == 0 || literal[start - 1] in ALLOWED_PRECEDING
            val target = if (validBoundary) parseReference(match.value, allowBareFile = false) else null
            if (target == null) continue
            if (start > cursor) {
                out.append(escapeHtml(literal.substring(cursor, start)))
            }
            out.append("<a href=\"${encodeHref(target)}\">${escapeHtml(match.value)}</a>")
            cursor = end
        }
        if (cursor == 0) return escapeHtml(literal)
        if (cursor < literal.length) {
            out.append(escapeHtml(literal.substring(cursor)))
        }
        return out.toString()
    }

    fun navigate(
        project: Project,
        href: String,
        component: JComponent? = null,
    ) {
        val target = decodeHref(href) ?: return
        val app = ApplicationManager.getApplication() ?: return
        app.executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val matches = resolveCandidates(project, target.path)
            app.invokeLater {
                if (project.isDisposed) return@invokeLater
                openMatches(project, matches, target, component)
            }
        }
    }

    private fun openMatches(
        project: Project,
        matches: List<VirtualFile>,
        target: Target,
        component: JComponent?,
    ) {
        when (matches.size) {
            0 ->
                component?.takeIf { it.isShowing }?.let { anchor ->
                    JBPopupFactory
                        .getInstance()
                        .createHtmlTextBalloonBuilder(
                            "File not found in project: <code>${escapeHtml(target.path)}</code>",
                            MessageType.WARNING,
                            null,
                        ).setFadeoutTime(3000)
                        .createBalloon()
                        .showInCenterOf(anchor)
                }

            1 -> openAtPosition(project, matches.single(), target)

            else -> {
                if (component == null || !component.isShowing) {
                    openAtPosition(project, matches.first(), target)
                    return
                }
                val basePath = project.basePath?.replace('\\', '/')?.trimEnd('/')
                val items =
                    matches.map { vf ->
                        val display =
                            if (basePath != null && vf.path.startsWith("$basePath/")) {
                                vf.path.removePrefix("$basePath/")
                            } else {
                                vf.path
                            }
                        display to vf
                    }
                JBPopupFactory
                    .getInstance()
                    .createPopupChooserBuilder(items.map { it.first })
                    .setTitle("Choose File")
                    .setItemChosenCallback { chosen ->
                        items.firstOrNull { it.first == chosen }?.second?.let { vf ->
                            openAtPosition(project, vf, target)
                        }
                    }.createPopup()
                    .showInCenterOf(component)
            }
        }
    }

    private fun openAtPosition(
        project: Project,
        file: VirtualFile,
        target: Target,
    ) {
        val startLine = ((target.line ?: 1) - 1).coerceAtLeast(0)
        val startColumn = ((target.column ?: 1) - 1).coerceAtLeast(0)
        val descriptor = OpenFileDescriptor(project, file, startLine, startColumn)
        val editor = FileEditorManager.getInstance(project).openTextEditor(descriptor, true) ?: return
        val endLineOneBased = target.endLine
        val startLineOneBased = target.line ?: 1
        if (endLineOneBased != null && endLineOneBased >= startLineOneBased) {
            val doc = editor.document
            if (doc.lineCount > 0) {
                val clampedStart = startLine.coerceIn(0, doc.lineCount - 1)
                val clampedEnd = (endLineOneBased - 1).coerceIn(clampedStart, doc.lineCount - 1)
                val selectionStart = doc.getLineStartOffset(clampedStart)
                val selectionEnd = doc.getLineEndOffset(clampedEnd)
                editor.caretModel.moveToOffset(selectionStart)
                editor.selectionModel.setSelection(selectionStart, selectionEnd)
            }
        } else {
            editor.selectionModel.removeSelection()
        }
    }

    private fun resolveCandidates(
        project: Project,
        rawPath: String,
    ): List<VirtualFile> {
        val cleaned = rawPath.trim().trimStart('.', '/').ifEmpty { rawPath.trim() }
        val direct = resolveDirectFile(project, rawPath.trim()) ?: resolveDirectFile(project, cleaned)
        if (direct != null) return listOf(direct)

        val normalizedSuffix = cleaned.replace('\\', '/').trimStart('/')
        val fileName = normalizedSuffix.substringAfterLast('/')
        if (fileName.isEmpty()) return emptyList()

        return runCatching {
            ReadAction.computeBlocking<List<VirtualFile>, RuntimeException> {
                if (project.isDisposed) return@computeBlocking emptyList()
                val all =
                    FilenameIndex
                        .getVirtualFilesByName(fileName, GlobalSearchScope.projectScope(project))
                        .filter { !it.isDirectory }
                val filtered =
                    if (normalizedSuffix.contains('/')) {
                        all.filter { it.path.replace('\\', '/').endsWith("/$normalizedSuffix") }.ifEmpty { all }
                    } else {
                        all
                    }
                filtered.sortedBy { it.path.length }
            }
        }.getOrDefault(emptyList())
    }

    private fun resolveDirectFile(
        project: Project,
        path: String,
    ): VirtualFile? {
        val relativeVfs =
            project
                .guessProjectDir()
                ?.findFileByRelativePath(path.replace('\\', '/'))
                ?.takeIf { !it.isDirectory }
        if (relativeVfs != null) return relativeVfs

        val fs = LocalFileSystem.getInstance()
        val supplied = File(path)
        if (supplied.isAbsolute) {
            return fs.findFileByIoFile(supplied)?.takeIf { !it.isDirectory }
        }
        val roots = listOfNotNull(ChatWorkingDirectory.path(project), project.basePath).distinct()
        for (root in roots) {
            val found = fs.findFileByIoFile(File(root, path))?.takeIf { !it.isDirectory }
            if (found != null) return found
        }
        return null
    }

    private fun parseReference(
        raw: String,
        allowBareFile: Boolean,
    ): Target? {
        if (raw.isEmpty() || raw.contains("://")) return null
        val parenMatch = PAREN_LINE_SUFFIX.find(raw)
        if (parenMatch != null) {
            val path = raw.substring(0, parenMatch.range.first)
            if (path.any { it.isWhitespace() || it in DISALLOWED_CHARS }) return null
            val line = parenMatch.groupValues[1].toIntOrNull()
            val endLine = parenMatch.groupValues[2].toIntOrNull()
            return path.takeIf { hasValidExtension(it, requireKnown = false) }?.let { Target(it, line, endLine) }
        }
        if (raw.any { it.isWhitespace() || it in DISALLOWED_CHARS }) return null
        val anchorMatch = ANCHOR_SUFFIX.find(raw)
        if (anchorMatch != null) {
            val path = raw.substring(0, anchorMatch.range.first)
            val line = anchorMatch.groupValues[1].toIntOrNull()
            val col = anchorMatch.groupValues[2].toIntOrNull()
            val endLine = anchorMatch.groupValues[3].toIntOrNull()
            return path.takeIf { hasValidExtension(it, requireKnown = false) }?.let {
                Target(it, line = line, endLine = endLine, column = col)
            }
        }
        val colonMatch = COLON_SUFFIX.find(raw)
        if (colonMatch != null && colonMatch.range.first > 1) {
            val path = raw.substring(0, colonMatch.range.first)
            val line = colonMatch.groupValues[1].toIntOrNull()
            val col = colonMatch.groupValues[2].toIntOrNull()
            val endLine = colonMatch.groupValues[3].toIntOrNull()
            return path.takeIf { hasValidExtension(it, requireKnown = false) }?.let {
                Target(it, line = line, endLine = endLine, column = col)
            }
        }
        if (!allowBareFile) return null
        return raw.takeIf { hasValidExtension(it, requireKnown = true) }?.let { Target(it) }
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

    private fun encodeHref(target: Target): String {
        val payload = "${target.path}\n${target.line ?: ""}\n${target.endLine ?: ""}\n${target.column ?: ""}"
        val encoded =
            Base64
                .getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.toByteArray(StandardCharsets.UTF_8))
        return REF_SCHEME + encoded
    }

    private fun decodeHref(href: String): Target? {
        if (href.startsWith(REF_SCHEME)) {
            val raw =
                runCatching {
                    String(Base64.getUrlDecoder().decode(href.removePrefix(REF_SCHEME)), StandardCharsets.UTF_8)
                }.getOrNull() ?: return null
            val parts = raw.split('\n')
            val path = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
            return Target(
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
            ?: normalized.takeIf { it.contains('/') || it.contains('\\') }?.let { Target(it) }
    }

    private fun escapeHtml(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private const val REF_SCHEME = "aicodingagent-ref:"
    private const val RANGE_SEP = "(?:[-\\u2013\\u2014\\u2212]|\\.\\.)"
    private val DISALLOWED_CHARS = setOf('(', ')', '[', ']', '{', '}', '<', '>', '"', '\'', ';', ',', '=', '`')
    private val ALLOWED_PRECEDING = setOf(' ', '\t', '\n', '\r', '(', '[', '"', '\'', '—', '–', '-', ',', ';')
    private val PAREN_LINE_SUFFIX = Regex("\\s+\\(lines?\\s+(\\d+)(?:$RANGE_SEP(\\d+))?\\)$")
    private val ANCHOR_SUFFIX = Regex("#L(\\d+)(?:C(\\d+)|${RANGE_SEP}L?(\\d+))?$")
    private val COLON_SUFFIX = Regex(":L?(\\d+)(?::(\\d+)|${RANGE_SEP}L?(\\d+))?$")
    private val PLAIN_TEXT_REF =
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
}
