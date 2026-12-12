package com.github.piotrszybicki.independentintelijaiplugin.settings

data class AgentRosterEntry(
    val name: String,
    val description: String,
    val prompt: String,
    val tools: List<String>,
    val configurationName: String,
    val model: String,
    val skills: List<String> = emptyList(),
    val mcpTools: List<String>? = null,
)
