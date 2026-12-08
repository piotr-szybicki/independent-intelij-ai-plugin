package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentToolPolicy
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationDefaultsConfig
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationToolResolverTest {
    @Test
    fun `resolves settings defaults and appends delegate tool for root chats`() {
        val resolver =
            resolver(
                builtIn = listOf("read_project_file", "edit_file_lines", "delete_file"),
                enabledBuiltIn = listOf("read_project_file", "edit_file_lines"),
            )

        val active = resolver.resolveActiveTools(ConversationTools.INHERIT, activeAgent = null)

        assertEquals(
            listOf("read_project_file", "edit_file_lines", "delegate_to_agent"),
            active.map { it.name },
        )
        assertEquals(
            listOf("read_project_file", "edit_file_lines", "delegate_to_agent"),
            resolver.inheritedTools(activeAgent = null).tools,
        )
    }

    @Test
    fun `respects explicit conversation defaults and suppresses delegation inside sub-agents`() {
        val resolver =
            resolver(
                builtIn = listOf("read_project_file", "edit_file_lines", "run_shell_command"),
                enabledBuiltIn = listOf("read_project_file", "edit_file_lines", "run_shell_command"),
                defaults =
                    ConversationDefaultsConfig(
                        tools = listOf("read_project_file"),
                        mcpTools = null,
                        skills = listOf("tdd"),
                    ),
            )
        val subAgent =
            AgentDefinition(
                name = "reviewer",
                description = "Reviews diffs",
                prompt = "Review only.",
                tools = AgentToolPolicy.parse("+run_shell_command"),
                origin = AgentDefinition.FILE,
            )

        val active = resolver.resolveActiveTools(ConversationTools.INHERIT, activeAgent = subAgent)

        assertEquals(listOf("read_project_file", "run_shell_command"), active.map { it.name })
        assertEquals(listOf("tdd"), resolver.defaultConversationTools().skills)
    }

    @Test
    fun `custom conversation tool selection overrides defaults and agent policy`() {
        val resolver =
            resolver(
                builtIn = listOf("read_project_file", "edit_file_lines", "delete_file"),
                enabledBuiltIn = listOf("read_project_file"),
            )
        val custom =
            ConversationTools(
                overridden = true,
                tools = listOf("delete_file"),
                mcpTools = emptyList(),
            )

        val active = resolver.resolveActiveTools(custom, activeAgent = null)

        assertEquals(listOf("delete_file"), active.map { it.name })
        assertEquals(custom.describe(), resolver.describeActive(custom, activeAgent = null))
    }

    private fun resolver(
        builtIn: List<String>,
        enabledBuiltIn: List<String>,
        defaults: ConversationDefaultsConfig = ConversationDefaultsConfig.DEFAULT,
    ): ConversationToolResolver {
        val builtInTools = builtIn.map(::fakeTool)
        val enabledSet = enabledBuiltIn.toSet()
        return ConversationToolResolver(
            ConversationToolResolver.Source(
                builtInTools = builtInTools,
                conversationDefaults = { defaults },
                enabledBuiltInDefaults = { builtInTools.filter { it.name in enabledSet } },
                allMcpTools = { emptyList() },
                enabledMcpTools = { emptyList() },
                createDelegateTool = { fakeTool("delegate_to_agent") },
            ),
        )
    }

    private fun fakeTool(name: String): AICodingAgentTool =
        object : AICodingAgentTool {
            override val name = name
            override val description = ""
            override val inputSchema = JsonObject()

            override fun execute(input: JsonObject): String = ""
        }
}
