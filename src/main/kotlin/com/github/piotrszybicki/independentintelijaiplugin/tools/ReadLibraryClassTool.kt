package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import java.util.Locale

class ReadLibraryClassTool(
    private val project: Project,
) : AICodingAgentTool {
    companion object {
        private const val MAX_CANDIDATES = 20

        private const val MAX_CHARS = 60_000
    }

    override val name = "read_library_class"
    override val description =
        "Reads a class from a library, framework or the JDK -- anything read_project_file cannot " +
            "reach. Takes a simple or qualified class name; qualify it if ambiguous. Returns real " +
            "source when a sources jar is present, decompiled bytecode otherwise. For a single " +
            "signature, use get_symbol_info."
    override val inputSchema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "name",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "Class name, e.g. \"RenameProcessor\" or " +
                                    "\"com.intellij.refactoring.rename.RenameProcessor\"",
                            )
                        },
                    )
                    add(
                        "start_line",
                        JsonObject().apply {
                            addProperty("type", "integer")
                            addProperty("description", "First line to read, 1-based and inclusive. Defaults to 1.")
                        },
                    )
                    add(
                        "source_path",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty("description", "Exact path chosen by the user from ambiguous class results.")
                        },
                    )
                    add(
                        "end_line",
                        JsonObject().apply {
                            addProperty("type", "integer")
                            addProperty("description", "Last line to read, 1-based and inclusive. Defaults to the end.")
                        },
                    )
                },
            )
            add("required", JsonArray().apply { add("name") })
        }

    override fun execute(input: JsonObject): String {
        val name =
            input
                .get("name")
                ?.asString
                ?.trim()
                .orEmpty()
        if (name.isEmpty()) return "Error: missing 'name'"
        val sourcePath =
            input
                .get("source_path")
                ?.asString
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        val resolution =
            try {
                LibraryClasses.resolve(project, name, MAX_CANDIDATES, sourcePath)
            } catch (e: Exception) {
                return "Error: could not look up \"$name\": ${e.message ?: e::class.java.simpleName}"
            }

        val candidate =
            when (resolution) {
                is LibraryClasses.Resolution.NotFound -> return formatNotFound(input, name, sourcePath)
                is LibraryClasses.Resolution.Ambiguous -> return formatAmbiguous(name, resolution.candidates)
                is LibraryClasses.Resolution.Found -> resolution.candidate
            }

        val text = readCandidateText(candidate) ?: return readFailureMessage(candidate)
        val range = LineRange(text)
        if (range.lineCount == 0) return "${candidate.qualifiedName} has no readable source."
        return formatLineRange(input, candidate, range)
    }

    private fun formatNotFound(
        input: JsonObject,
        name: String,
        sourcePath: String?,
    ): String {
        val start = input.get("start_line")?.asInt ?: 1
        val end = input.get("end_line")?.asInt
        if (start < 1) return "Error: start_line must be 1 or greater"
        if (end != null && end < start) {
            return "Error: end_line ($end) must not be less than start_line ($start)"
        }
        val error =
            if (sourcePath != null) {
                "No class named \"$name\" matches the selected source_path \"$sourcePath\"."
            } else {
                "No class named \"$name\" is visible to this project. Check the spelling, and " +
                    "note this searches the project's libraries and SDK -- a class from a dependency " +
                    "that is not on the classpath will not be found."
            }
        return classNotFoundWithSuggestions(error, name) { simpleName ->
            LibrarySuggestions.suggestions(project, simpleName)
        }
    }

    private fun formatAmbiguous(
        name: String,
        candidates: List<LibraryClasses.Candidate>,
    ): String =
        "\"$name\" is ambiguous - ${candidates.size} classes match:\n" +
            candidates.joinToString("\n") { "  ${it.qualifiedName} - ${it.virtualFile.path}" } +
            "\n\nAsk the user to choose a result using the ask tool, then call read_library_class " +
            "again with the chosen exact path as source_path."

    private fun readCandidateText(candidate: LibraryClasses.Candidate): String? =
        runCatching {
            ReadAction.computeBlocking<String, RuntimeException> {
                FileDocumentManager.getInstance().getDocument(candidate.virtualFile)?.text
                    ?: candidate.file.text.orEmpty()
            }
        }.getOrNull()

    private fun readFailureMessage(candidate: LibraryClasses.Candidate): String =
        "Error: could not read ${candidate.qualifiedName}. A compiled class needs the Java Bytecode " +
            "Decompiler plugin to be readable; if it is disabled, only the signature is available " +
            "through get_symbol_info."

    private fun formatLineRange(
        input: JsonObject,
        candidate: LibraryClasses.Candidate,
        range: LineRange,
    ): String {
        val start = input.get("start_line")?.asInt ?: 1
        val end = input.get("end_line")?.asInt ?: range.lineCount
        if (start < 1) return "Error: start_line must be 1 or greater"
        if (start > range.lineCount) {
            return "Error: start_line $start is past the end of ${candidate.qualifiedName} (${range.lineCount} lines)"
        }
        if (end < start) return "Error: end_line ($end) must not be less than start_line ($start)"

        val lastLine = end.coerceAtMost(range.lineCount)
        val width = lastLine.toString().length
        val body =
            (start..lastLine).joinToString("\n") { line ->
                "%${width}d  %s".format(Locale.ROOT, line, range.lines[line - 1])
            }

        val header =
            "${candidate.qualifiedName} - ${candidate.virtualFile.name}, " +
                "lines $start-$lastLine of ${range.lineCount}" + provenance(candidate)
        if (body.length <= MAX_CHARS) return "$header\n$body"

        val shown = body.take(MAX_CHARS).substringBeforeLast("\n")
        return "$header\n$shown\n\n[TRUNCATED at $MAX_CHARS characters. Request a narrower line " +
            "range to see the rest.]"
    }

    private fun provenance(candidate: LibraryClasses.Candidate): String {
        if (candidate.fromSources) return "  (source)"

        val library = candidate.libraryName?.let { " for $it" }.orEmpty()
        return "  (decompiled - no sources attached$library; comments and Javadoc are absent, and " +
            "parameter names may be synthetic. attach_library_sources can fetch them, with the " +
            "user's approval, if that missing detail actually matters here.)"
    }
}

internal fun classNotFoundWithSuggestions(
    error: String,
    requested: String,
    search: (String) -> List<LibraryClasses.Suggestion>,
): String {
    val simpleName = requested.substringAfterLast('.')
    val packageName = requested.substringBeforeLast('.', "")
    val suggestions =
        try {
            search(simpleName)
                .distinctBy { it.qualifiedName to it.sourcePath }
                .sortedWith(
                    compareByDescending<LibraryClasses.Suggestion> {
                        packageName.isNotEmpty() &&
                            (
                                it.qualifiedName.substringBeforeLast('.', "") == packageName ||
                                    it.publicImport?.substringBeforeLast('.', "") == packageName
                            )
                    }.thenBy { it.qualifiedName }
                        .thenBy { it.sourcePath },
                ).take(5)
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    if (suggestions.isEmpty()) return "$error\n\nNo suggestions are available."
    return error + "\n\nPossible matches:\n" +
        suggestions.joinToString("\n") { candidate ->
            "- Qualified name: ${candidate.qualifiedName}\n  Definition source: ${candidate.sourcePath}" +
                candidate.publicImport?.let { "\n  Public import: $it" }.orEmpty()
        } + "\n\nRetry with the definition source path and class name."
}
