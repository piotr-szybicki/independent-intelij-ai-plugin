package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.intellij.openapi.project.Project

object ProjectSystemPrompt {
    const val DEFAULT_PROMPT = "You are a coding assistant inside IntelliJ IDEA."

    private val REFERENCE = Regex("""\$\{(env|sys):([A-Za-z_][A-Za-z0-9_.-]*)}""")

    fun expand(
        text: String,
        environment: (String) -> String? = System::getenv,
        systemProperty: (String) -> String? = System::getProperty,
    ): String =
        REFERENCE.replace(text) { match ->
            val name = match.groupValues[2]
            val value =
                when (match.groupValues[1]) {
                    "env" -> environment(name)
                    else -> systemProperty(name)
                }
            value ?: match.value
        }

    fun read(project: Project): String {
        val configured = WorkspaceConfigurationState.getInstance(project).state.systemPrompt
        val raw = configured.ifBlank { DEFAULT_PROMPT }
        return expand(raw)
    }
}
