package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalBroker
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.LibraryOrderEntry
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.ActionCallback
import java.util.UUID

class AttachLibrarySourcesTool(
    private val project: Project,
) : AICodingAgentTool {
    companion object {
        private const val EP_NAME = "com.intellij.attachSourcesProvider"
        private const val MAX_CANDIDATES = 20

        private const val DEFAULT_TIMEOUT_SECONDS = 180
        private const val MAX_TIMEOUT_SECONDS = 600
    }

    @Volatile
    private var approvalBroker: ApprovalBroker? = null

    fun bindApprovalBroker(broker: ApprovalBroker?) {
        approvalBroker = broker
    }

    override val interruptible = false

    override val name = "attach_library_sources"
    override val description =
        "Downloads and attaches a library's sources so its classes read as source instead of " +
            "decompiled bytecode. Worth it only when read_library_class reports decompiled output " +
            "and the comments or parameter names matter. Asks the user first: it downloads over " +
            "the network and changes the project's library configuration."
    override val inputSchema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "class_name",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "A class from the library whose sources are wanted, simple or fully qualified",
                            )
                        },
                    )
                    add(
                        "action",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty(
                                "description",
                                "Which attach action to run, when a previous call reported more than one. Omit " +
                                    "when there is only one, which is the usual case.",
                            )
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
                        "timeout_seconds",
                        JsonObject().apply {
                            addProperty("type", "integer")
                            addProperty(
                                "description",
                                "How long to wait for the download. Defaults to $DEFAULT_TIMEOUT_SECONDS, " +
                                    "maximum $MAX_TIMEOUT_SECONDS.",
                            )
                        },
                    )
                },
            )
            add("required", JsonArray().apply { add("class_name") })
        }

    override fun execute(input: JsonObject): String = execute(input, ToolExecutionContext("", "", ""))

    override fun execute(
        input: JsonObject,
        context: ToolExecutionContext,
    ): String {
        val className =
            input
                .get("class_name")
                ?.asString
                ?.trim()
                .orEmpty()
        if (className.isEmpty()) return "Error: missing 'class_name'"
        val sourcePath =
            input
                .get("source_path")
                ?.asString
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val requested =
            input
                .get("action")
                ?.asString
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val timeoutSeconds =
            (input.get("timeout_seconds")?.asInt ?: DEFAULT_TIMEOUT_SECONDS).coerceIn(1, MAX_TIMEOUT_SECONDS)

        val candidate =
            when (val resolution = LibraryClasses.resolve(project, className, MAX_CANDIDATES, sourcePath)) {
                is LibraryClasses.Resolution.NotFound -> return notFoundMessage(className, sourcePath)
                is LibraryClasses.Resolution.Ambiguous -> return ambiguousMessage(className, resolution.candidates)
                is LibraryClasses.Resolution.Found -> resolution.candidate
            }

        validateCandidate(candidate)?.let { return it }
        val entries = libraryOrderEntries(candidate)
        if (entries.isEmpty()) {
            return "${candidate.qualifiedName} is not part of a library the project declares, so " +
                "there is nothing to attach sources to."
        }
        val library = candidate.libraryName ?: entries.first().libraryName ?: "this library"
        val actions =
            try {
                findActions(entries, candidate)
            } catch (e: Exception) {
                return "Error: could not ask the IDE for source-attachment actions: " +
                    (e.message ?: e::class.java.simpleName)
            }

        val chosen =
            selectAction(actions, requested, library)
                ?: return selectActionMessage(actions, requested, library)
        declineMessage(chosen.label, library, timeoutSeconds, context)?.let { return it }

        return perform(chosen, entries, library, timeoutSeconds, candidate.qualifiedName)
    }

    private class AttachAction(
        val label: String,
        val target: Any,
    )

    private fun findActions(
        entries: List<LibraryOrderEntry>,
        candidate: LibraryClasses.Candidate,
    ): List<AttachAction> {
        val providers = ExtensionPointName.create<Any>(EP_NAME).extensionsIfPointIsRegistered
        if (providers.isEmpty()) return emptyList()

        val found = mutableListOf<AttachAction>()
        ReadAction.runBlocking<RuntimeException> {
            for (provider in providers) {
                val actions =
                    runCatching {
                        call(provider, "getActions", 2, entries, candidate.file) as? Collection<*>
                    }.getOrNull() ?: continue

                for (action in actions.filterNotNull()) {
                    val label = runCatching { call(action, "getName", 0) as? String }.getOrNull()
                    if (label.isNullOrBlank()) continue
                    found.add(AttachAction(label, action))
                }
            }
        }
        return found
    }

    private fun perform(
        action: AttachAction,
        entries: List<LibraryOrderEntry>,
        library: String,
        timeoutSeconds: Int,
        qualifiedName: String,
    ): String {
        val callback =
            try {
                var result: Any? = null
                var failure: Exception? = null
                ApplicationManager.getApplication().invokeAndWait {
                    try {
                        result = call(action.target, "perform", 1, entries)
                    } catch (e: Exception) {
                        failure = e
                    }
                }
                failure?.let { throw it }
                result as? ActionCallback
            } catch (e: Exception) {
                return "Error running \"${action.label}\" for $library: ${e.message ?: e::class.java.simpleName}"
            } ?: return "\"${action.label}\" was started for $library, but the IDE reported no result to " +
                "wait on. Check whether sources appeared with read_library_class."

        if (!callback.waitFor(timeoutSeconds * 1000L)) {
            return "\"${action.label}\" is still running after ${timeoutSeconds}s. It continues in " +
                "the IDE -- check again later with read_library_class."
        }
        if (callback.isRejected) {
            return "\"${action.label}\" failed for $library" +
                callback.error?.let { ": $it" }.orEmpty() +
                ". The sources may simply not be published for this version."
        }

        val now = LibraryClasses.resolve(project, qualifiedName, MAX_CANDIDATES)
        val attached = (now as? LibraryClasses.Resolution.Found)?.candidate?.fromSources == true

        return if (attached) {
            "Attached sources for $library. read_library_class will now return real source for " +
                "$qualifiedName, with its comments and Javadoc."
        } else {
            "\"${action.label}\" completed for $library, but $qualifiedName still resolves to " +
                "compiled code. The sources may not be published for this version, or the project " +
                "may need reimporting before the IDE picks them up."
        }
    }

    private fun confirm(
        actionLabel: String,
        library: String,
        timeoutSeconds: Int,
        context: ToolExecutionContext,
    ): ApprovalDecision {
        val broker = approvalBroker ?: return ApprovalDecision.Denied("No approval broker is available.")
        val id = context.toolUseId.ifBlank { UUID.randomUUID().toString() }
        return broker.requestApproval(
            ApprovalRequest.LibrarySources(
                id = id,
                conversationId = context.conversationId,
                library = library,
                actionLabel = actionLabel,
                timeoutSeconds = timeoutSeconds,
            ),
        )
    }

    private fun call(
        target: Any,
        name: String,
        arity: Int,
        vararg args: Any?,
    ): Any? {
        val method =
            target.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == arity }
                ?: throw NoSuchMethodException("$name/$arity on ${target.javaClass.name}")
        method.isAccessible = true
        return method.invoke(target, *args)
    }

    private fun notFoundMessage(
        className: String,
        sourcePath: String?,
    ): String =
        if (sourcePath != null) {
            "No class named \"$className\" matches the selected source_path \"$sourcePath\"."
        } else {
            "No class named \"$className\" is visible to this project."
        }

    private fun ambiguousMessage(
        className: String,
        candidates: List<LibraryClasses.Candidate>,
    ): String =
        "\"$className\" is ambiguous — ${candidates.size} classes match:\n" +
            candidates.joinToString("\n") { "  ${it.qualifiedName} - ${it.virtualFile.path}" } +
            "\n\nAsk the user to choose a result using the ask tool, then call attach_library_sources " +
            "again with the chosen exact path as source_path."

    private fun validateCandidate(candidate: LibraryClasses.Candidate): String? =
        when {
            candidate.inProject ->
                "${candidate.qualifiedName} is part of this project, not a library -- its source " +
                    "is already there. Use read_project_file."
            candidate.fromSources ->
                "${candidate.qualifiedName} already has sources attached" +
                    candidate.libraryName?.let { " ($it)" }.orEmpty() +
                    ". read_library_class will return real source for it."
            else -> null
        }

    private fun libraryOrderEntries(candidate: LibraryClasses.Candidate): List<LibraryOrderEntry> =
        ReadAction.computeBlocking<List<LibraryOrderEntry>, RuntimeException> {
            ProjectFileIndex
                .getInstance(project)
                .getOrderEntriesForFile(candidate.virtualFile)
                .filterIsInstance<LibraryOrderEntry>()
        }

    private fun selectAction(
        actions: List<AttachAction>,
        requested: String?,
        library: String,
    ): AttachAction? =
        when {
            actions.isEmpty() || library.isEmpty() -> null
            requested != null ->
                actions.firstOrNull { it.label.equals(requested, ignoreCase = true) }
                    ?: actions.firstOrNull { it.label.contains(requested, ignoreCase = true) }
            actions.size == 1 -> actions.single()
            else -> null
        }

    private fun selectActionMessage(
        actions: List<AttachAction>,
        requested: String?,
        library: String,
    ): String =
        when {
            actions.isEmpty() ->
                "The IDE offers no way to attach sources for $library. That usually means the " +
                    "project is not imported from a build tool that can fetch them, or the sources are " +
                    "simply not published. The user can still attach a jar by hand through Project " +
                    "Structure | Libraries."
            requested != null ->
                "Error: no attach action matching \"$requested\". Available:\n" +
                    actions.joinToString("\n") { "  ${it.label}" }
            else ->
                "${actions.size} ways to attach sources for $library:\n" +
                    actions.joinToString("\n") { "  ${it.label}" } +
                    "\n\nCall again with 'action' set to one of these."
        }

    private fun declineMessage(
        actionLabel: String,
        library: String,
        timeoutSeconds: Int,
        context: ToolExecutionContext,
    ): String? =
        when (val decision = confirm(actionLabel, library, timeoutSeconds, context)) {
            is ApprovalDecision.Approved -> null
            is ApprovalDecision.Denied -> {
                val reason =
                    decision.message
                        ?.takeIf { it.isNotBlank() }
                        ?.let { ": $it" }
                        .orEmpty()
                "The user declined to download sources for $library$reason. Carry on with the " +
                    "decompiled version, which is usually enough to read an API."
            }
            ApprovalDecision.Cancelled -> "The user cancelled downloading sources for $library."
        }
}
