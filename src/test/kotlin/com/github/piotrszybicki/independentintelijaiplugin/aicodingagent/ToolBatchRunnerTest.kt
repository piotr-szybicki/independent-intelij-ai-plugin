package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ToolBatchRunnerTest {
    private fun toolUse(id: String) =
        JsonObject().apply {
            addProperty("type", "tool_use")
            addProperty("id", id)
            addProperty("name", "tool")
        }

    private fun assistant(vararg blocks: JsonObject) =
        ChatMessage(
            "assistant",
            JsonArray().apply { blocks.forEach(::add) },
        )

    @Test
    fun `dangling tool calls are answered with one user message`() {
        val history = mutableListOf(ChatMessage.text("user", "hi"), assistant(toolUse("a"), toolUse("b")))

        ToolBatchRunner.answerDanglingToolUse(history)

        assertEquals(3, history.size)
        val answer = history.last()
        assertEquals("user", answer.role)
        assertEquals(listOf("a", "b"), answer.content.map { it.asJsonObject.get("tool_use_id").asString })
        answer.content.forEach {
            assertEquals("tool_result", it.asJsonObject.get("type").asString)
            assertEquals(
                "This tool never ran: the turn ended with an error before it started.",
                it.asJsonObject.get("content").asString,
            )
        }
    }

    @Test
    fun `text blocks next to tool calls are not answered`() {
        val text =
            JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", "working")
            }
        val history = mutableListOf(assistant(text, toolUse("a")))

        ToolBatchRunner.answerDanglingToolUse(history)

        assertEquals(listOf("a"), history.last().content.map { it.asJsonObject.get("tool_use_id").asString })
    }

    @Test
    fun `history is left alone when nothing is dangling`() {
        val empty = mutableListOf<ChatMessage>()
        ToolBatchRunner.answerDanglingToolUse(empty)
        assertEquals(0, empty.size)

        val endsWithUser = mutableListOf(ChatMessage.text("user", "hi"))
        ToolBatchRunner.answerDanglingToolUse(endsWithUser)
        assertEquals(1, endsWithUser.size)

        val plainAssistant = mutableListOf(ChatMessage.text("assistant", "done"))
        ToolBatchRunner.answerDanglingToolUse(plainAssistant)
        assertEquals(1, plainAssistant.size)
    }
}
