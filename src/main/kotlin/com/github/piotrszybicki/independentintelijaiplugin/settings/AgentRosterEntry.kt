package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.google.gson.JsonArray
import com.google.gson.JsonObject

data class AgentRosterEntry(
    val name: String,
    val description: String,
    val prompt: String,
    val tools: List<String>,
    val configurationName: String,
    val model: String,
    /*
     * The skills this agent starts its chats with switched on. Chats begin with none otherwise,
     * so this is how an agent that is meant to follow a written procedure gets it without the
     * user typing /name first.
     */
    val skills: List<String> = emptyList(),
    val mcpTools: List<String>? = null,
) {
    fun toJson(): JsonObject =
        JsonObject().apply {
            addProperty(NAME, name)
            addProperty(DESCRIPTION, description)
            addProperty(PROMPT, prompt)
            add(TOOLS, JsonArray().apply { tools.forEach { add(it) } })
            mcpTools?.let { names -> add(MCP_TOOLS, JsonArray().apply { names.forEach { add(it) } }) }
            add(SKILLS, JsonArray().apply { skills.forEach { add(it) } })
            addProperty(CONFIGURATION, configurationName)
            addProperty(MODEL, model)
        }

    companion object {
        const val NAME = "name"
        const val DESCRIPTION = "description"
        const val PROMPT = "prompt"
        const val TOOLS = "tools"
        const val MCP_TOOLS = "mcp-tools"
        const val SKILLS = "skills"
        const val CONFIGURATION = "configuration"
        const val MODEL = "model"
    }
}
