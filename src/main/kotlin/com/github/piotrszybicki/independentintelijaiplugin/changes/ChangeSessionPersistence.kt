package com.github.piotrszybicki.independentintelijaiplugin.changes

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

internal object ChangeSessionPersistence {
    private val log = Logger.getInstance(ChangeSessionPersistence::class.java)

    data class Restored(
        val baselines: Map<VirtualFile, String>,
        val deletions: Map<VirtualFile, ChangeSessionService.DeletedFile>,
    )

    fun encode(
        baselines: Map<VirtualFile, String>,
        deletions: Collection<ChangeSessionService.DeletedFile>,
    ): ChangeSessionService.StoredState =
        ChangeSessionService.StoredState().apply {
            baselines.forEach { (file, text) ->
                entries.add(
                    ChangeSessionService.StoredEntry().apply {
                        path = file.path
                        content = Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))
                    },
                )
            }
            deletions.forEach { deletion ->
                entries.add(
                    ChangeSessionService.StoredEntry().apply {
                        path = deletion.parent.path + "/" + deletion.file.name
                        relativePath = deletion.relativePath
                        content = Base64.getEncoder().encodeToString(deletion.contents)
                        deleted = true
                    },
                )
            }
        }

    fun decode(state: ChangeSessionService.StoredState): Restored {
        val fs = LocalFileSystem.getInstance()
        val baselines = LinkedHashMap<VirtualFile, String>()
        val deletions = LinkedHashMap<VirtualFile, ChangeSessionService.DeletedFile>()
        for (entry in state.entries) {
            try {
                val bytes = Base64.getDecoder().decode(entry.content)
                if (entry.deleted) {
                    val path = File(entry.path)
                    val parent = fs.findFileByIoFile(path.parentFile) ?: continue
                    val file = LightVirtualFile(path.name)
                    deletions[file] = ChangeSessionService.DeletedFile(file, parent, entry.relativePath, bytes)
                } else {
                    val file = fs.findFileByPath(entry.path) ?: continue
                    baselines[file] = String(bytes, StandardCharsets.UTF_8)
                }
            } catch (e: Exception) {
                log.warn("Could not restore pending change for ${entry.path}", e)
            }
        }
        return Restored(baselines, deletions)
    }
}
