package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonObject
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.lang.LanguageStructureViewBuilder
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import java.util.Locale

open class GetFileStructureTool(
    private val project: Project,
    private val classMode: Boolean = false,
) : AICodingAgentTool {
    companion object {
        private const val DEFAULT_MAX_DEPTH = 3
        private const val DEFAULT_MAX_ITEMS = 300
        private const val MAX_CANDIDATES = 20
        private const val MAX_ERROR_CHARS = 500
    }

    override val name = if (classMode) "get_class_structure" else "get_file_structure"
    override val description =
        if (classMode) {
            "Outline a source class from the project, libraries, or JDK, including declaration line ranges. " +
                "Provide the fully qualified class name when available."
        } else {
            "Outline a non-source file by project-relative path, such as a configuration file. " +
                "For Java, Kotlin, Python, and other source files, use get_class_structure instead."
        }
    override val inputSchema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            val parameter = if (classMode) "class_name" else "path"
            add(
                "properties",
                JsonObject().apply {
                    add(
                        parameter,
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                if (classMode) {
                                    "Class name; provide the fully qualified name when available."
                                } else {
                                    "File path relative to the project root."
                                },
                            )
                        },
                    )
                    if (classMode) {
                        add(
                            "source_path",
                            JsonObject().apply {
                                addProperty("type", "string")
                                addProperty(
                                    "description",
                                    "Exact path chosen by the user from ambiguous class results.",
                                )
                            },
                        )
                    }
                },
            )
            add(
                "required",
                com.google.gson
                    .JsonArray()
                    .apply { add(parameter) },
            )
            addProperty("additionalProperties", false)
        }

    override fun execute(input: JsonObject): String {
        val path = trimmedArg(input, "path")
        val className = trimmedArg(input, "class_name")
        val sourcePath = trimmedArg(input, "source_path")

        validateArgs(path, className)?.let { return it }

        val source = if (path != null) fromPath(path) else fromClassName(requireNotNull(className), sourcePath)
        val target =
            when (source) {
                is Source.Error -> return source.message
                is Source.Resolved -> source
            }

        val outline =
            try {
                compute(target.file, DEFAULT_MAX_DEPTH, DEFAULT_MAX_ITEMS)
            } catch (_: ProcessCanceledException) {
                return "Error: outlining ${target.label} was cancelled before it finished."
            } catch (e: Exception) {
                return "Error: could not outline ${target.label}: ${describe(e)}"
            } ?: return "Error: could not read ${target.label}."

        return when {
            !outline.supported ->
                "No structure available for ${target.label} -- the IDE has no outline for this " +
                    "file type. Use ${if (path != null) "read_project_file" else "read_library_class"} instead."
            outline.entries.isEmpty() ->
                "${target.label} has no declarations to outline (${outline.lineCount} lines)."
            else -> formatOutline(target.label, outline)
        }
    }

    private fun trimmedArg(
        input: JsonObject,
        name: String,
    ): String? =
        input
            .get(name)
            ?.asString
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun validateArgs(
        path: String?,
        className: String?,
    ): String? =
        when {
            classMode && (className == null || path != null) -> "Error: give only 'class_name'"
            !classMode && (path == null || className != null) -> "Error: give only 'path'"
            path != null && className != null -> "Error: give either 'path' or 'class_name', not both"
            else -> null
        }

    private fun formatOutline(
        label: String,
        outline: Outline,
    ): String {
        val width = outline.lineCount.toString().length
        val columnWidth = width * 2 + 1
        val blankRange = " ".repeat(columnWidth)

        return buildString {
            append(label).append(" — ").append(outline.lineCount).append(" lines, ")
            append(outline.entries.size).append(" declaration(s)")
            if (outline.truncated) append(" (truncated at $DEFAULT_MAX_ITEMS)")
            append(":\n")
            for (entry in outline.entries) {
                append(formatEntryRange(entry, width)?.padStart(columnWidth) ?: blankRange)
                append("  ")
                append("  ".repeat(entry.depth))
                append(entry.label)
                append('\n')
            }
        }
    }

    private fun formatEntryRange(
        entry: Entry,
        width: Int,
    ): String? =
        when {
            entry.startLine != null && entry.endLine != null -> {
                val start = "%${width}d".format(Locale.ROOT, entry.startLine)
                val end = "%${width}d".format(Locale.ROOT, entry.endLine)
                if (entry.startLine == entry.endLine) start else "$start-$end"
            }
            entry.startLine != null -> "%${width}d".format(Locale.ROOT, entry.startLine)
            entry.endLine != null -> "%${width}d".format(Locale.ROOT, entry.endLine)
            else -> null
        }

    private sealed interface Source {
        class Resolved(
            val file: PsiFile,
            val label: String,
        ) : Source

        class Error(
            val message: String,
        ) : Source
    }

    private fun fromPath(path: String): Source {
        val vf =
            PsiTargets.resolveProjectFile(project, path)
                ?: return Source.Error(
                    "Error: path is outside the project directory or does not exist: $path. For a class " +
                        "from a library or the JDK, use 'class_name' instead.",
                )
        if (vf.isDirectory) return Source.Error("Error: not a file: $path")

        val psiFile =
            PsiTargets.resolvePsiFile(project, path)
                ?: return Source.Error("Error: could not open $path as a source file.")
        return Source.Resolved(psiFile, path)
    }

    private fun fromClassName(
        className: String,
        sourcePath: String?,
    ): Source {
        val resolution =
            try {
                LibraryClasses.resolve(project, className, MAX_CANDIDATES, sourcePath)
            } catch (e: Exception) {
                return Source.Error("Error: could not look up \"$className\": ${e.message ?: e::class.java.simpleName}")
            }

        return when (resolution) {
            is LibraryClasses.Resolution.NotFound ->
                Source.Error(
                    if (sourcePath != null) {
                        "No class named \"$className\" matches the selected source_path \"$sourcePath\"."
                    } else {
                        "No class named \"$className\" is visible to this project. Check the spelling, and " +
                            "note this searches the project's own sources plus its libraries and SDK."
                    },
                )

            is LibraryClasses.Resolution.Ambiguous ->
                Source.Error(
                    "\"$className\" is ambiguous — ${resolution.candidates.size} classes match:\n" +
                        resolution.candidates.joinToString("\n") { "  ${it.qualifiedName} - ${it.virtualFile.path}" } +
                        "\n\nAsk the user to choose a result using the ask tool, then call get_class_structure " +
                        "again with the chosen exact path as source_path.",
                )

            is LibraryClasses.Resolution.Found ->
                Source.Resolved(resolution.candidate.file, resolution.candidate.qualifiedName)
        }
    }

    private class Entry(
        val depth: Int,
        val startLine: Int?,
        val endLine: Int?,
        val label: String,
    )

    private class Outline(
        val entries: List<Entry>,
        val lineCount: Int,
        val truncated: Boolean,
        val supported: Boolean,
    )

    private fun compute(
        psiFile: PsiFile,
        maxDepth: Int,
        maxItems: Int,
    ): Outline? = ReadAction.computeBlocking<Outline?, RuntimeException> { build(psiFile, maxDepth, maxItems) }

    private fun describe(e: Exception): String {
        val message =
            e.message
                ?.replace('\n', ' ')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return e::class.java.simpleName
        val capped = if (message.length <= MAX_ERROR_CHARS) message else message.take(MAX_ERROR_CHARS) + "…"
        return "${e::class.java.simpleName}: $capped"
    }

    private fun build(
        psiFile: PsiFile,
        maxDepth: Int,
        maxItems: Int,
    ): Outline? {
        val text = psiFile.text ?: return null
        val lines = Lines(text)

        val builder = LanguageStructureViewBuilder.getInstance().getStructureViewBuilder(psiFile)
        if (builder !is TreeBasedStructureViewBuilder) {
            return Outline(emptyList(), lines.count, truncated = false, supported = false)
        }

        val model = builder.createStructureViewModel(null)
        try {
            val entries = mutableListOf<Entry>()
            val truncated = walk(model.root.children, 0, maxDepth, maxItems, entries, lines)
            return Outline(entries, lines.count, truncated, supported = true)
        } finally {
            Disposer.dispose(model)
        }
    }

    private fun walk(
        elements: Array<TreeElement>,
        depth: Int,
        maxDepth: Int,
        maxItems: Int,
        entries: MutableList<Entry>,
        lines: Lines,
    ): Boolean {
        if (depth >= maxDepth) return false

        for (element in elements) {
            if (entries.size >= maxItems) return true

            val presentation = element.presentation
            val text = presentation.presentableText?.trim().orEmpty()
            val location = presentation.locationString?.trim()

            if (text.isEmpty()) {
                if (walk(element.children, depth, maxDepth, maxItems, entries, lines)) return true
                continue
            }

            val label = if (location.isNullOrEmpty()) text else "$text  $location"
            val range = lineRangeOf(element, lines)
            entries.add(Entry(depth, range?.first, range?.second, label))

            if (walk(element.children, depth + 1, maxDepth, maxItems, entries, lines)) return true
        }
        return false
    }

    private fun lineRangeOf(
        element: TreeElement,
        lines: Lines,
    ): Pair<Int?, Int?>? {
        val psi = (element as? StructureViewTreeElement)?.value as? PsiElement ?: return null
        if (!psi.isValid) return null
        val range = psi.textRange ?: return null
        val start = lines.lineAt(range.startOffset)
        val endOffset = (range.endOffset - 1).coerceAtLeast(range.startOffset)
        val end = lines.lineAt(endOffset)
        return start to end
    }

    private class Lines(
        text: String,
    ) {
        private val starts: IntArray

        val count: Int

        init {
            val split = LineRange(text).lines
            count = split.size
            starts = IntArray(split.size)
            var offset = 0
            for (i in split.indices) {
                starts[i] = offset
                offset += split[i].length + 1
            }
        }

        fun lineAt(offset: Int): Int? {
            if (count == 0) return null
            val found = java.util.Arrays.binarySearch(starts, offset)
            val index = if (found >= 0) found else (-found - 2).coerceAtLeast(0)
            return index + 1
        }
    }
}
