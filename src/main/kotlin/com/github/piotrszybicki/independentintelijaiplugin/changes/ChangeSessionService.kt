package com.github.piotrszybicki.independentintelijaiplugin.changes

import com.github.piotrszybicki.independentintelijaiplugin.tools.PsiTargets
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

// Cohesive IntelliJ project service for change tracking, persistence, and hunk review.
@Suppress("TooManyFunctions")
@Service(Service.Level.PROJECT)
@State(name = "AICodingAgentPendingChanges", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class ChangeSessionService(
    private val project: Project,
) : Disposable,
    PersistentStateComponent<ChangeSessionService.StoredState> {
    fun interface Listener {
        fun onSessionChanged(changedFileCount: Int)
    }

    class StoredState {
        @Suppress("DoubleMutabilityForCollection")
        var entries: MutableList<StoredEntry> = mutableListOf()
    }

    class StoredEntry {
        var path: String = ""
        var relativePath: String = ""
        var content: String = ""
        var deleted: Boolean = false
    }

    override fun getState(): StoredState =
        synchronized(lock) { ChangeSessionPersistence.encode(baselines, deletions.values) }

    override fun loadState(state: StoredState) {
        val restored = ChangeSessionPersistence.decode(state)
        synchronized(lock) {
            baselines.clear()
            baselines.putAll(restored.baselines)
            deletions.clear()
            deletions.putAll(restored.deletions)
        }
        ApplicationManager.getApplication().invokeLater({
            synchronized(lock) { baselines.toMap() }.forEach { (file, baseline) ->
                display.show(file, baseline)
            }
            notifyListeners()
        }, project.disposed)
    }

    fun displayPath(file: VirtualFile): String =
        synchronized(lock) { deletions[file]?.relativePath } ?: PsiTargets.relativePath(project, file)

    private val log = Logger.getInstance(ChangeSessionService::class.java)
    private val lock = Any()
    private val baselines = LinkedHashMap<VirtualFile, String>()
    private val deletions = LinkedHashMap<VirtualFile, DeletedFile>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val captureDepth = AtomicInteger(0)
    private val display: ChangeDisplay =
        CompositeChangeDisplay(
            listOf(
                LineStatusTrackerDisplay(project),
                InlineDiffDisplay(project, ::acceptHunk, ::rejectHunk),
            ),
        )

    init {
        Disposer.register(this, display as Disposable)

        EditorFactory.getInstance().eventMulticaster.addDocumentListener(
            object : DocumentListener {
                override fun beforeDocumentChange(event: DocumentEvent) = captureBaseline(event.document)
            },
            this,
        )

        project.messageBus.connect(this).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun fileOpened(
                    source: FileEditorManager,
                    file: VirtualFile,
                ) {
                    val baseline = synchronized(lock) { baselines[file] } ?: return
                    display.show(file, baseline)
                }
            },
        )
    }

    fun beginCapture() {
        captureDepth.incrementAndGet()
    }

    fun endCapture() {
        captureDepth.decrementAndGet()
    }

    fun trackDeletion(
        file: VirtualFile,
        delete: () -> Unit,
    ) {
        val deleted = snapshotForDeletion(file)
        delete()

        synchronized(lock) {
            baselines.remove(file)
            deletions[file] = deleted
        }
        display.clear(file)
        notifyListeners()
    }

    private fun snapshotForDeletion(file: VirtualFile): DeletedFile {
        val baseline = synchronized(lock) { baselines[file] }
        val document = FileDocumentManager.getInstance().getDocument(file)
        val contents =
            when {
                baseline != null -> baseline.toByteArray(file.charset)
                document != null -> document.text.toByteArray(file.charset)
                else -> file.contentsToByteArray()
            }
        return DeletedFile(
            file = file,
            parent = requireNotNull(file.parent) { "Cannot track deletion of a file without a parent" },
            relativePath = PsiTargets.relativePath(project, file),
            contents = contents,
        )
    }

    internal data class DeletedFile(
        val file: VirtualFile,
        val parent: VirtualFile,
        val relativePath: String,
        val contents: ByteArray,
    )

    fun isDeleted(file: VirtualFile): Boolean = synchronized(lock) { file in deletions }

    private fun restoreDeletion(deleted: DeletedFile): Boolean = ChangeDocumentWriter.restoreDeletion(this, deleted)

    private fun changedFilesSnapshot(): List<VirtualFile> =
        synchronized(lock) {
            buildList {
                addAll(baselines.keys)
                addAll(deletions.keys)
            }
        }

    private fun changedPathsSnapshot(): List<String> =
        synchronized(lock) {
            buildList {
                baselines.keys.mapTo(this) { PsiTargets.relativePath(project, it) }
                deletions.values.mapTo(this) { it.relativePath }
            }
        }

    private fun clearTrackedChanges() {
        val files =
            synchronized(lock) {
                (baselines.keys + deletions.keys).also {
                    baselines.clear()
                    deletions.clear()
                }
            }
        files.forEach(display::clear)
    }

    private fun captureBaseline(document: Document) {
        if (captureDepth.get() <= 0) return

        if (CommandProcessor.getInstance().currentCommandName == null) return

        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (!file.isInLocalFileSystem) return

        var added = false
        synchronized(lock) {
            if (!baselines.containsKey(file)) {
                baselines[file] = document.text
                added = true
            }
        }

        ApplicationManager.getApplication().invokeLater({
            val baseline = synchronized(lock) { baselines[file] }
            if (baseline != null) display.show(file, baseline)
            if (added) notifyListeners()
        }, project.disposed)
    }

    fun flushToDisk() {
        saveNow(synchronized(lock) { baselines.keys.toList() })
    }

    private fun saveNow(files: Collection<VirtualFile>) = ChangeDocumentWriter.saveNow(files)

    val changedFileCount: Int
        get() = synchronized(lock) { baselines.size + deletions.size }

    fun baselineFor(file: VirtualFile): String? = synchronized(lock) { baselines[file] }

    fun changedFiles(): List<VirtualFile> = changedFilesSnapshot()

    fun changedPaths(): List<String> = changedPathsSnapshot()

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        val count = changedFileCount
        ApplicationManager.getApplication().invokeLater({
            listeners.forEach { it.onSessionChanged(count) }
        }, project.disposed)
    }

    fun acceptHunk(
        file: VirtualFile,
        hunk: Hunk,
    ) {
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return
        val baseline = synchronized(lock) { baselines[file] } ?: return
        val merged =
            ChangeHunkOperations.mergeAccepted(baseline, document.text, hunk) ?: run {
                log.info("Skipping stale accept on ${file.path}: $hunk no longer fits the file")
                return
            }
        settle(file, merged, document)
    }

    fun rejectHunk(
        file: VirtualFile,
        hunk: Hunk,
    ) {
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return
        val baseline = synchronized(lock) { baselines[file] } ?: return
        if (!document.isWritable) return
        val restored =
            ChangeHunkOperations.restoreRejected(baseline, document.text, hunk) ?: run {
                log.info("Skipping stale reject on ${file.path}: $hunk no longer fits the file")
                return
            }
        WriteCommandAction.runWriteCommandAction(
            project,
            "Reject AI Change",
            null,
            Runnable { document.setText(restored) },
        )
        settle(file, baseline, document)
    }

    private fun settle(
        file: VirtualFile,
        newBaseline: String,
        document: Document,
    ) {
        saveNow(listOf(file))

        val done = document.text == newBaseline
        synchronized(lock) {
            if (done) baselines.remove(file) else baselines[file] = newBaseline
        }
        if (done) display.clear(file) else display.show(file, newBaseline)
        notifyListeners()
    }

    fun approveAll() {
        clearTrackedChanges()
        notifyListeners()
    }

    fun revertAll(): List<String> {
        val snapshot = synchronized(lock) { LinkedHashMap(baselines) }
        val deletedSnapshot = synchronized(lock) { deletions.values.toList() }
        if (snapshot.isEmpty() && deletedSnapshot.isEmpty()) return emptyList()

        val failed = mutableListOf<String>()
        val documentManager = FileDocumentManager.getInstance()

        WriteCommandAction.runWriteCommandAction(
            project,
            "Revert AI Changes",
            null,
            Runnable {
                for ((file, baseline) in snapshot) {
                    val document = documentManager.getDocument(file)
                    if (document == null || !document.isWritable) {
                        failed.add(PsiTargets.relativePath(project, file))
                        continue
                    }
                    if (document.text != baseline) {
                        document.setText(baseline)
                    }
                }
                for (deleted in deletedSnapshot) {
                    if (!restoreDeletion(deleted)) failed.add(deleted.relativePath)
                }
            },
        )

        saveNow(snapshot.keys)

        if (failed.isNotEmpty()) {
            log.warn("Could not revert ${failed.size} file(s): ${failed.joinToString()}")
        }

        clearTrackedChanges()
        notifyListeners()
        return failed
    }

    override fun dispose() {
        synchronized(lock) {
            baselines.clear()
            deletions.clear()
        }
        listeners.clear()
    }

    companion object {
        fun getInstance(project: Project): ChangeSessionService = project.getService(ChangeSessionService::class.java)
    }
}
