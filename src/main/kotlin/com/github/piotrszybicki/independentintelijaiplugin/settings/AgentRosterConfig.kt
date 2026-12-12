package com.github.piotrszybicki.independentintelijaiplugin.settings

data class AgentRosterConfig(
    val agents: List<AgentRosterEntry>,
) {
    fun forAgent(name: String): AgentRosterEntry? = agents.firstOrNull { it.name == name }

    companion object {
        val EMPTY = AgentRosterConfig(emptyList())
    }
}
