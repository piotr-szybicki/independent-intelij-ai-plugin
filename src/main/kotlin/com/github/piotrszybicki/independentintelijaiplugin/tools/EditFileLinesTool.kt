package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager

class EditFileLinesTool(
    private val project: Project,
) : AICodingAgentTool {
    private companion object {
        const val REPLACE = "replace"
        const val INSERT = "insert"
    }

    override val name = "edit_file_lines"
    override val description =
        "Edits a project file by 1-based inclusive line numbers, as read_project_file returns " +
            "them -- read the file first. mode='replace' swaps start_line..end_line for " +
            "'content'; mode='insert' puts 'content' above start_line (1 to prepend, last+1 to " +
            "append). Do not include line-number prefixes in 'content'."
    override val inputSchema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "path",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty("description", "File path relative to the project root, e.g. src/Main.kt")
                        },
                    )
                    add(
                        "mode",
                        JsonObject().apply {
                            addProperty("type", "string")
                            add(
                                "enum",
                                JsonArray().apply {
                                    add(REPLACE)
                                    add(INSERT)
                                },
                            )
                            addProperty(
                                "description",
                                "'replace' to overwrite a line range, 'insert' to add lines without removing any",
                            )
                        },
                    )
                    add(
                        "start_line",
                        JsonObject().apply {
                            addProperty("type", "integer")
                            addProperty(
                                "description",
                                "For 'replace', the first line to overwrite. For 'insert', the line the new " +
                                    "content is placed above.",
                            )
                        },
                    )
                    add(
                        "end_line",
                        JsonObject().apply {
                            addProperty("type", "integer")
                            addProperty(
                                "description",
                                "For 'replace', the last line to overwrite (inclusive). Ignored for 'insert'.",
                            )
                        },
                    )
                    add(
                        "content",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty("description", "The new lines, without line-number prefixes")
                        },
                    )
                },
            )
            add(
                "required",
                JsonArray().apply {
                    add("path")
                    add("mode")
                    add("start_line")
                    add("content")
                },
            )
        }

    private data class EditRequest(
        val path: String,
        val mode: String,
        val startLine: Int,
        val endLine: Int,
        val content: String,
    )

    override fun execute(input: JsonObject): String {
        val request = parseRequest(input) ?: return parseError(input)
        val vf =
            PsiTargets.resolveProjectFile(project, request.path)
                ?: return "Error: file not found or outside project: ${request.path}"

        var result: String? = null
        ApplicationManager.getApplication().invokeAndWait {
            WriteCommandAction.runWriteCommandAction(
                project,
                "Edit Lines",
                null,
                Runnable { result = applyEdit(vf, request) },
            )
        }
        return result ?: "Error: edit did not run"
    }

    private fun parseRequest(input: JsonObject): EditRequest? {
        val path = input.get("path")?.asString ?: return null
        val mode = input.get("mode")?.asString?.takeIf { it == REPLACE || it == INSERT } ?: return null
        val startLine = input.get("start_line")?.asInt ?: return null
        val rawContent = input.get("content")?.asString ?: return null
        if (mode == REPLACE && input.get("end_line") == null) return null
        val endLine = input.get("end_line")?.asInt ?: startLine
        return EditRequest(path, mode, startLine, endLine, rawContent.replace("\r\n", "\n").replace('\r', '\n'))
    }

    private fun parseError(input: JsonObject): String {
        if (input.get("path")?.asString == null) return "Error: missing 'path'"
        val mode = input.get("mode")?.asString ?: return "Error: missing 'mode'"
        if (mode != REPLACE && mode != INSERT) return "Error: mode must be '$REPLACE' or '$INSERT', got '$mode'"
        if (input.get("start_line")?.asInt == null) return "Error: missing 'start_line'"
        if (input.get("content")?.asString == null) return "Error: missing 'content'"
        return "Error: 'end_line' is required when mode is '$REPLACE'"
    }

    private fun applyEdit(
        vf: com.intellij.openapi.vfs.VirtualFile,
        request: EditRequest,
    ): String {
        val document =
            FileDocumentManager.getInstance().getDocument(vf)
                ?: return "Error: cannot open document for ${request.path}"
        if (!document.isWritable) return "Error: ${request.path} is read-only"

        val range = LineRange(document.text)
        validate(request.mode, request.startLine, request.endLine, range, request.path)?.let { return it }

        val (from, to, newText) = computeReplacement(range, request)
        document.replaceString(from, to, newText)
        PsiDocumentManager.getInstance(project).commitDocument(document)

        val added = LineRange(newText).lineCount
        return if (request.mode == REPLACE) {
            val removed = request.endLine - request.startLine + 1
            "Replaced lines ${request.startLine}-${request.endLine} of ${request.path} ($removed line(s) removed, $added added)."
        } else {
            "Inserted $added line(s) into ${request.path} above line ${request.startLine}."
        }
    }

    private fun computeReplacement(
        range: LineRange,
        request: EditRequest,
    ): Triple<Int, Int, String> {
        val from = range.startOffset(request.startLine)
        if (request.mode == REPLACE) {
            val to = range.startOffset(request.endLine + 1)
            val text =
                if (to < range.text.length && !request.content.endsWith("\n")) {
                    "${request.content}\n"
                } else {
                    request.content
                }
            return Triple(from, to, text)
        }
        val text =
            when {
                from == range.text.length && !range.endsWithNewline && range.text.isNotEmpty() ->
                    if (request.content.startsWith("\n")) request.content else "\n${request.content}"
                request.content.endsWith("\n") -> request.content
                else -> "${request.content}\n"
            }
        return Triple(from, from, text)
    }

    private fun validate(
        mode: String,
        startLine: Int,
        endLine: Int,
        range: LineRange,
        path: String,
    ): String? {
        if (startLine < 1) return "Error: start_line must be 1 or greater"

        if (mode == INSERT) {
            if (startLine > range.lineCount + 1) {
                return "Error: start_line $startLine is past the end of $path (${range.lineCount} lines); " +
                    "use ${range.lineCount + 1} to append"
            }
            return null
        }

        if (range.lineCount == 0) return "Error: $path is empty; use mode='$INSERT' to add lines"
        if (startLine > range.lineCount) {
            return "Error: start_line $startLine is past the end of $path (${range.lineCount} lines)"
        }
        if (endLine < startLine) {
            return "Error: end_line ($endLine) must not be less than start_line ($startLine)"
        }
        if (endLine > range.lineCount) {
            return "Error: end_line $endLine is past the end of $path (${range.lineCount} lines)"
        }
        return null
    }
}
