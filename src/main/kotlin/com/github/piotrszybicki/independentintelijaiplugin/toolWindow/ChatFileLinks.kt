package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.tools.ChatWorkingDirectory
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.impl.FileEditorOpenOptions
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import kotlinx.coroutines.runBlocking
import java.io.File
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
        val target = if (insideLink) null else ChatFileLinkParser.parseReference(literal.trim(), allowBareFile = true)
        if (target == null) {
            val fg = ChatColors.hex(ChatColors.inlineCodeForeground)
            return "<code style=\"background-color: $bg; color: $fg;\">$escaped</code>"
        }
        val fg = ChatColors.hex(ChatColors.accent)
        val href = ChatFileLinkParser.encodeHref(target)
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
        for (match in ChatFileLinkParser.PLAIN_TEXT_REF.findAll(literal)) {
            val start = match.range.first
            val end = match.range.last + 1
            val validBoundary = start == 0 || literal[start - 1] in ChatFileLinkParser.ALLOWED_PRECEDING
            val target =
                if (validBoundary) ChatFileLinkParser.parseReference(match.value, allowBareFile = false) else null
            if (target == null) continue
            if (start > cursor) {
                out.append(escapeHtml(literal.substring(cursor, start)))
            }
            out.append("<a href=\"${ChatFileLinkParser.encodeHref(target)}\">${escapeHtml(match.value)}</a>")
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
        val target = ChatFileLinkParser.decodeHref(href) ?: return
        val app = ApplicationManager.getApplication() ?: return
        app.executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val matches = resolveCandidates(project, target.path)
            if (matches.size == 1 || (matches.size > 1 && (component == null || !component.isShowing))) {
                openFileOffEdt(project, matches.first(), target)
                return@executeOnPooledThread
            }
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

            1 -> openAtPositionAsync(project, matches.single(), target)

            else -> {
                if (component == null || !component.isShowing) {
                    openAtPositionAsync(project, matches.first(), target)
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
                            openAtPositionAsync(project, vf, target)
                        }
                    }.createPopup()
                    .showInCenterOf(component)
            }
        }
    }

    private fun openAtPositionAsync(
        project: Project,
        file: VirtualFile,
        target: Target,
    ) {
        val app = ApplicationManager.getApplication() ?: return
        app.executeOnPooledThread {
            openFileOffEdt(project, file, target)
        }
    }

    private fun openFileOffEdt(
        project: Project,
        file: VirtualFile,
        target: Target,
    ) {
        if (project.isDisposed) return
        val app = ApplicationManager.getApplication() ?: return
        val manager = FileEditorManagerEx.getInstanceEx(project)
        val options =
            FileEditorOpenOptions()
                .withRequestFocus(true)
                .withSelectAsCurrent(true)
        val composite = runBlocking { manager.openFile(file, options) }
        val editor =
            composite.allEditors
                .filterIsInstance<TextEditor>()
                .firstOrNull()
                ?.editor ?: return
        app.invokeLater {
            if (project.isDisposed || editor.isDisposed) return@invokeLater
            navigateEditor(project, file, editor, target)
        }
    }

    private fun navigateEditor(
        project: Project,
        file: VirtualFile,
        editor: Editor,
        target: Target,
    ) {
        val startLine = ((target.line ?: 1) - 1).coerceAtLeast(0)
        val startColumn = ((target.column ?: 1) - 1).coerceAtLeast(0)
        OpenFileDescriptor(project, file, startLine, startColumn).navigateIn(editor)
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

    private fun escapeHtml(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
}
