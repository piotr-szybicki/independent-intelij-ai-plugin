package com.github.piotrszybicki.independentintelijaiplugin.settings

/**
 * Default tools, skills, and output token limits for new chats in this workspace.
 *
 * `tools` and `mcpTools` are null when not overridden (meaning workspace built-in/MCP defaults
 * decide), whereas an empty list means new chats explicitly start with none of them.
 */
data class ConversationDefaultsConfig(
    val tools: List<String>?,
    val mcpTools: List<String>?,
    val skills: List<String>,
    val maxToolOutputTokens: Int = 500,
    val checkToolOutputTokens: Boolean = true,
) {
    val saysNothing: Boolean
        get() =
            tools == null &&
                mcpTools == null &&
                skills.isEmpty() &&
                maxToolOutputTokens == 500 &&
                checkToolOutputTokens

    companion object {
        val DEFAULT = ConversationDefaultsConfig(null, null, emptyList())
    }
}
