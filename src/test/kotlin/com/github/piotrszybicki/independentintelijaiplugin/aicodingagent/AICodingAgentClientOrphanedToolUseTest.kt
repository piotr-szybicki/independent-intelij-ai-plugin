package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AICodingAgentClientOrphanedToolUseTest {
    @Test
    fun `answers a tool_use the following message left unanswered`() {
        val messages =
            listOf(
                ChatMessage.text("user", "go"),
                ChatMessage("assistant", toolUse("toolu_1")),
            )

        val repaired = AICodingAgentClient.withOrphanedToolUsesAnswered(messages)

        assertEquals(3, repaired.size)
        assertEquals("user", repaired.last().role)
        assertEquals(setOf("toolu_1"), resultIds(repaired.last()))
    }

    @Test
    fun `merges into the existing results rather than inserting a message`() {
        val messages =
            listOf(
                ChatMessage("assistant", toolUse("toolu_1", "toolu_2")),
                ChatMessage("user", toolResult("toolu_2")),
            )

        val repaired = AICodingAgentClient.withOrphanedToolUsesAnswered(messages)

        assertEquals(2, repaired.size)
        assertEquals(setOf("toolu_1", "toolu_2"), resultIds(repaired[1]))
    }

    @Test
    fun `leaves a well-formed conversation alone`() {
        val messages =
            listOf(
                ChatMessage.text("user", "go"),
                ChatMessage("assistant", toolUse("toolu_1")),
                ChatMessage("user", toolResult("toolu_1")),
            )

        val repaired = AICodingAgentClient.withOrphanedToolUsesAnswered(messages)

        assertEquals(messages, repaired)
    }

    @Test
    fun `does not count an unrelated user message as an answer`() {
        val messages =
            listOf(
                ChatMessage("assistant", toolUse("toolu_1")),
                ChatMessage.text("user", "never mind, do something else"),
            )

        val repaired = AICodingAgentClient.withOrphanedToolUsesAnswered(messages)

        assertEquals(2, repaired.size)
        assertEquals(setOf("toolu_1"), resultIds(repaired[1]))
        assertEquals(2, repaired[1].content.size())
    }

    private fun toolUse(vararg ids: String): JsonArray {
        val content = JsonArray()
        ids.forEach { id ->
            content.add(
                JsonObject().apply {
                    addProperty("type", "tool_use")
                    addProperty("id", id)
                    addProperty("name", "read_project_file")
                },
            )
        }
        return content
    }

    private fun toolResult(vararg ids: String): JsonArray {
        val content = JsonArray()
        ids.forEach { id ->
            content.add(
                JsonObject().apply {
                    addProperty("type", "tool_result")
                    addProperty("tool_use_id", id)
                    addProperty("content", "ok")
                },
            )
        }
        return content
    }

    private fun resultIds(message: ChatMessage): Set<String> =
        message.content
            .filter { it.isJsonObject && it.asJsonObject.get("type")?.asString == "tool_result" }
            .map { it.asJsonObject.get("tool_use_id").asString }
            .toSet()
}
