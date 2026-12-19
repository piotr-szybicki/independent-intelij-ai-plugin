package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.refactoring.move.moveFilesOrDirectories.MoveFilesOrDirectoriesProcessor
import com.intellij.refactoring.rename.RenameProcessor
import java.io.File

class MoveFileTool(
    private val project: Project,
) : AICodingAgentTool {
    override val name = "move_file"
    override val description =
        "Moves or renames a project file, creating missing target directories and updating " +
            "references to it. Fails if the target path already exists."
    override val inputSchema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "from",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "Current file path relative to the project root, e.g. src/Main.kt",
                            )
                        },
                    )
                    add(
                        "to",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "New file path relative to the project root, including the file name, " +
                                    "e.g. src/app/App.kt",
                            )
                        },
                    )
                },
            )
            add(
                "required",
                JsonArray().apply {
                    add("from")
                    add("to")
                },
            )
        }

    override fun execute(input: JsonObject): String {
        val fromPath = input.get("from")?.asString ?: return "Error: missing 'from'"
        val toPath = input.get("to")?.asString ?: return "Error: missing 'to'"
        val source =
            PsiTargets.resolveProjectPath(project, fromPath)
                ?: return "Error: path is outside the project directory: $fromPath"
        val target =
            PsiTargets.resolveProjectPath(project, toPath)
                ?: return "Error: path is outside the project directory: $toPath"

        validateMove(source, target, fromPath, toPath)?.let { return it }

        val plan = MovePlan.of(source, target)
        if (plan.blocked) {
            return "Error: cannot move and rename in one step -- both $fromPath's name in the target " +
                "directory and ${target.name} in the source directory are taken. Move to a free " +
                "intermediate path first."
        }

        val vf =
            PsiTargets.resolveProjectFile(project, fromPath)
                ?: return "Error: $fromPath is not loaded in the IDE's file system"
        val targetDirVf =
            createDirectory(target.parentFile.path)
                ?: return "Error: cannot create target directory ${target.parentFile.path}"

        val psiFile =
            ReadAction.computeBlocking<PsiFile?, RuntimeException> { PsiManager.getInstance(project).findFile(vf) }
        val psiDir =
            ReadAction.computeBlocking<PsiDirectory?, RuntimeException> {
                PsiManager.getInstance(project).findDirectory(targetDirVf)
            }

        performMove(vf, targetDirVf, psiFile, psiDir, target.name, plan)?.let {
            return "Error moving $fromPath to $toPath: $it"
        }
        return "Moved $fromPath to $toPath."
    }

    private data class MovePlan(
        val renaming: Boolean,
        val moving: Boolean,
        val renameFirst: Boolean,
        val blocked: Boolean,
    ) {
        companion object {
            fun of(
                source: File,
                target: File,
            ): MovePlan {
                val renaming = source.name != target.name
                val moving = source.parentFile != target.parentFile
                val renameFirst = !File(source.parentFile, target.name).exists()
                val moveFirst = !File(target.parentFile, source.name).exists()
                return MovePlan(renaming, moving, renameFirst, renaming && moving && !renameFirst && !moveFirst)
            }
        }
    }

    private fun validateMove(
        source: File,
        target: File,
        fromPath: String,
        toPath: String,
    ): String? =
        when {
            !source.exists() -> "Error: file not found: $fromPath"
            source.isDirectory -> "Error: $fromPath is a directory; move its files individually"
            target.exists() -> "Error: $toPath already exists"
            target.name.isEmpty() -> "Error: 'to' has no file name: $toPath"
            source == target -> "Error: 'from' and 'to' are the same file"
            else -> null
        }

    private fun performMove(
        vf: com.intellij.openapi.vfs.VirtualFile,
        targetDirVf: com.intellij.openapi.vfs.VirtualFile,
        psiFile: PsiFile?,
        psiDir: PsiDirectory?,
        targetName: String,
        plan: MovePlan,
    ): String? {
        var error: String? = null
        ApplicationManager.getApplication().invokeAndWait {
            try {
                if (psiFile == null || psiDir == null) {
                    moveOnDisk(vf, targetDirVf, targetName)
                } else if (plan.renameFirst) {
                    if (plan.renaming) rename(psiFile, targetName)
                    if (plan.moving) move(psiFile, psiDir)
                } else {
                    if (plan.moving) move(psiFile, psiDir)
                    if (plan.renaming) rename(psiFile, targetName)
                }
            } catch (e: Exception) {
                error = e.message
            }
        }
        return error
    }

    private fun rename(
        psiFile: PsiFile,
        newName: String,
    ) {
        RenameProcessor(project, psiFile, newName, false, false).apply { setPreviewUsages(false) }.run()
    }

    private fun move(
        psiFile: PsiFile,
        targetDir: PsiDirectory,
    ) {
        MoveFilesOrDirectoriesProcessor(project, arrayOf(psiFile), targetDir, false, false, null, null).run()
    }

    private fun moveOnDisk(
        vf: VirtualFile,
        targetDir: VirtualFile,
        newName: String,
    ) {
        WriteCommandAction.runWriteCommandAction(
            project,
            "Move File",
            null,
            Runnable {
                if (vf.parent != targetDir) vf.move(this, targetDir)
                if (vf.name != newName) vf.rename(this, newName)
            },
        )
    }

    private fun createDirectory(path: String): VirtualFile? {
        var created: VirtualFile? = null
        ApplicationManager.getApplication().invokeAndWait {
            WriteCommandAction.runWriteCommandAction(
                project,
                "Create Directory",
                null,
                Runnable {
                    created = runCatching { VfsUtil.createDirectoryIfMissing(path) }.getOrNull()
                },
            )
        }
        return created
    }
}
