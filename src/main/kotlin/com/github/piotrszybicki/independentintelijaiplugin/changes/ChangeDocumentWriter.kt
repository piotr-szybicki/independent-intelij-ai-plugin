package com.github.piotrszybicki.independentintelijaiplugin.changes

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VirtualFile

internal object ChangeDocumentWriter {
    private val log = Logger.getInstance(ChangeDocumentWriter::class.java)

    fun saveNow(files: Collection<VirtualFile>) {
        if (files.isEmpty()) return
        val documentManager = FileDocumentManager.getInstance()

        val save =
            Runnable {
                WriteAction.run<RuntimeException> {
                    for (file in files) {
                        val document = documentManager.getDocument(file) ?: continue
                        if (!documentManager.isDocumentUnsaved(document)) continue
                        try {
                            documentManager.saveDocument(document)
                        } catch (e: Exception) {
                            log.warn("Could not save ${file.path}: ${e.message}")
                        }
                    }
                }
            }

        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) save.run() else application.invokeAndWait(save)
    }

    fun restoreDeletion(
        requestor: Any,
        deleted: ChangeSessionService.DeletedFile,
    ): Boolean {
        if (!deleted.parent.isValid || deleted.parent.findChild(deleted.file.name) != null) return false

        return runCatching {
            val restored = deleted.parent.createChildData(requestor, deleted.file.name)
            restored.setBinaryContent(deleted.contents)
        }.onFailure { error ->
            log.warn("Could not restore ${deleted.relativePath}: ${error.message}")
        }.isSuccess
    }
}
