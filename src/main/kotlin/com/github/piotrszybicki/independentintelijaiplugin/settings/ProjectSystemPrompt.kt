package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.project.Project
import java.nio.file.Files
import java.nio.file.Path

object ProjectSystemPrompt {
    private const val FILE_NAME = "AGENT.MD"
    private val REFERENCE = Regex("""\$\{(env|sys):([A-Za-z_][A-Za-z0-9_.-]*)}""")

    fun read(
        root: Path?,
        environment: (String) -> String? = System::getenv,
        systemProperty: (String) -> String? = System::getProperty,
    ): String {
        requireNotNull(root) { "The project has no root directory for $FILE_NAME." }
        val file = root.resolve(FILE_NAME)
        require(Files.isRegularFile(file)) { "A readable $FILE_NAME is required in the project root: $file" }
        val text =
            try {
                Files.readString(file)
            } catch (e: Exception) {
                throw IllegalStateException("Cannot read $file: ${e.message}", e)
            }
        return REFERENCE.replace(text) { match ->
            val name = match.groupValues[2]
            val value =
                when (match.groupValues[1]) {
                    "env" -> environment(name)
                    else -> systemProperty(name)
                }
            value ?: match.value
        }
    }

    fun read(project: Project): String = read(project.basePath?.let { Path.of(it) })

    fun unavailableReason(project: Project): String? = runCatching { read(project) }.exceptionOrNull()?.message
}
