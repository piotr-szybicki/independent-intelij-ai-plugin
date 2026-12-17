package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiProtocolTest {
    private val tool =
        ToolDefinition(
            "read_project_file",
            "Reads a file.",
            JsonObject().apply { addProperty("type", "object") },
        )

    @Test
    fun `sends the conversation as input, not messages`() {
        val body = OpenAiProtocol.responsesRequest("gpt-5", 100, "be brief", listOf(user("hi")), emptyList())

        assertFalse("the field this whole layer exists because of", body.has("messages"))
        assertEquals("be brief", body.get("instructions").asString)
        assertEquals(100, body.get("max_output_tokens").asInt)
        assertFalse("the conversation is resent in full, so there is nothing to store", body.get("store").asBoolean)

        val item = body.getAsJsonArray("input")[0].asJsonObject
        assertEquals("user", item.get("role").asString)
        assertEquals(
            "input_text",
            item
                .getAsJsonArray("content")[0]
                .asJsonObject
                .get("type")
                .asString,
        )
    }

    @Test
    fun `replays an assistant turn as output_text`() {
        val body =
            OpenAiProtocol.responsesRequest(
                "gpt-5",
                100,
                null,
                listOf(user("hi"), ChatMessage("assistant", JsonArray().apply { add(textBlock("hello")) })),
                emptyList(),
            )

        val item = body.getAsJsonArray("input")[1].asJsonObject
        assertEquals("assistant", item.get("role").asString)
        assertEquals(
            "output_text",
            item
                .getAsJsonArray("content")[0]
                .asJsonObject
                .get("type")
                .asString,
        )
    }

    @Test
    fun `writes calls and their answers as their own input items`() {
        val body =
            OpenAiProtocol.responsesRequest(
                "gpt-5",
                100,
                null,
                listOf(
                    assistantToolUse("call_1", "read_project_file", """{"path":"a.kt"}"""),
                    ChatMessage("user", JsonArray().apply { add(toolResultBlock("call_1", "contents")) }),
                ),
                emptyList(),
            )

        val input = body.getAsJsonArray("input")
        assertEquals("function_call", input[0].asJsonObject.get("type").asString)
        assertEquals("call_1", input[0].asJsonObject.get("call_id").asString)
        assertEquals("function_call_output", input[1].asJsonObject.get("type").asString)
        assertEquals("call_1", input[1].asJsonObject.get("call_id").asString)
        assertEquals("contents", input[1].asJsonObject.get("output").asString)
    }

    @Test
    fun `sends the cache key on the Responses shape too`() {
        val named =
            OpenAiProtocol.responsesRequest(
                "gpt-5",
                100,
                "be brief",
                listOf(user("hi")),
                listOf(tool),
                cacheKey = "chat-1",
            )
        val anonymous = OpenAiProtocol.responsesRequest("gpt-5", 100, null, listOf(user("hi")), emptyList())

        assertEquals("chat-1", named.get("prompt_cache_key").asString)
        assertFalse(anonymous.has("prompt_cache_key"))
    }

    @Test
    fun `declares a tool flat rather than nested`() {
        val body = OpenAiProtocol.responsesRequest("gpt-5", 100, null, listOf(user("hi")), listOf(tool))

        val declared = body.getAsJsonArray("tools")[0].asJsonObject
        assertEquals("function", declared.get("type").asString)
        assertEquals("read_project_file", declared.get("name").asString)
        assertFalse(declared.has("function"))
    }

    @Test
    fun `reads output items into text and tool use`() {
        val turn =
            OpenAiProtocol.parseResponses(
                json(
                    """
            {"status":"completed","output":[
              {"type":"reasoning","summary":[]},
              {"type":"message","role":"assistant","content":[{"type":"output_text","text":"looking"}]},
              {"type":"function_call","id":"fc_1","call_id":"call_1","name":"read_project_file","arguments":"{\"path\":\"a.kt\"}"}
            ]}
        """,
                ),
            )

        assertEquals(2, turn.content.size())
        assertEquals(
            "looking",
            turn.content[0]
                .asJsonObject
                .get("text")
                .asString,
        )
        assertEquals(
            "call_1",
            turn.content[1]
                .asJsonObject
                .get("id")
                .asString,
        )
        assertEquals(
            "a.kt",
            turn.content[1]
                .asJsonObject
                .getAsJsonObject("input")
                .get("path")
                .asString,
        )
        assertEquals("tool_use", turn.stopReason)
    }

    @Test
    fun `maps an incomplete response onto max_tokens`() {
        val turn =
            OpenAiProtocol.parseResponses(
                json(
                    """
            {"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},
             "output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"half a sen"}]}]}
        """,
                ),
            )

        assertEquals("max_tokens", turn.stopReason)
    }

    @Test
    fun `survives incomplete_details being JSON null on a finished response`() {
        val turn =
            OpenAiProtocol.parseResponses(
                json(
                    """
            {"status":"completed","incomplete_details":null,
             "output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"done"}]}],
             "usage":{"input_tokens":9,"output_tokens":3,"input_tokens_details":{"cached_tokens":8}}}
        """,
                ),
            )

        assertEquals("end_turn", turn.stopReason)
        assertEquals(1, turn.usage?.input_tokens)
        assertEquals(8, turn.usage?.cache_read_input_tokens)
    }

    @Test
    fun `splits a recorded Foundry usage block the way the bill reads`() {
        val turn =
            OpenAiProtocol.parseResponses(
                json(
                    """
            {"status":"completed",
             "output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}],
             "usage":{"input_tokens":4771,"input_tokens_details":{"cache_write_tokens":0,"cached_tokens":4608},
                      "output_tokens":165,"total_tokens":4936}}
        """,
                ),
            )

        assertEquals(163, turn.usage?.input_tokens)
        assertEquals(4608, turn.usage?.cache_read_input_tokens)
        assertEquals(0, turn.usage?.cache_creation_input_tokens)
        assertEquals(165, turn.usage?.output_tokens)
    }

    @Test
    fun `reports a response with no output rather than returning nothing`() {
        val failure = runCatching { OpenAiProtocol.parseResponses(json("""{"status":"completed"}""")) }
        assertTrue(failure.exceptionOrNull() is AICodingAgentApiException)
    }

    @Test
    fun `drops a thinking block rather than sending it on`() {
        val thinking =
            ChatMessage(
                "assistant",
                JsonArray().apply {
                    add(
                        JsonObject().apply {
                            addProperty("type", "thinking")
                            addProperty("thinking", "hmm")
                        },
                    )
                    add(textBlock("done"))
                },
            )

        val body = OpenAiProtocol.responsesRequest("gpt-5", 100, null, listOf(thinking), emptyList())

        val input = body.getAsJsonArray("input")
        assertEquals(1, input.size())
        assertEquals(
            "done",
            input[0]
                .asJsonObject
                .getAsJsonArray("content")[0]
                .asJsonObject
                .get("text")
                .asString,
        )
    }

    @Test
    fun `a call id parsed out of a response comes back on the answer`() {
        val turn =
            OpenAiProtocol.parseResponses(
                json(
                    """
            {"status":"completed","output":[
              {"type":"function_call","id":"fc_1","call_id":"call_xyz","name":"read_project_file","arguments":"{}"}
            ]}
        """,
                ),
            )

        val history =
            listOf(
                ChatMessage("assistant", turn.content),
                ChatMessage("user", JsonArray().apply { add(toolResultBlock("call_xyz", "ok")) }),
            )
        val body = OpenAiProtocol.responsesRequest("gpt-5", 100, null, history, emptyList())

        val input = body.getAsJsonArray("input")
        assertEquals("function_call", input[0].asJsonObject.get("type").asString)
        assertEquals("call_xyz", input[0].asJsonObject.get("call_id").asString)
        assertEquals("function_call_output", input[1].asJsonObject.get("type").asString)
        assertEquals("call_xyz", input[1].asJsonObject.get("call_id").asString)
        assertNull(input[1].asJsonObject.get("id"))
    }

    private fun json(raw: String): JsonObject = JsonParser.parseString(raw.trimIndent()).asJsonObject

    private fun user(text: String) = ChatMessage.text("user", text)

    private fun assistantToolUse(
        id: String,
        name: String,
        arguments: String,
    ) = ChatMessage(
        "assistant",
        JsonArray().apply {
            add(
                JsonObject().apply {
                    addProperty("type", "tool_use")
                    addProperty("id", id)
                    addProperty("name", name)
                    add("input", JsonParser.parseString(arguments).asJsonObject)
                },
            )
        },
    )

    private fun textBlock(text: String) =
        JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", text)
        }

    private fun toolResultBlock(
        id: String,
        text: String,
    ) = JsonObject().apply {
        addProperty("type", "tool_result")
        addProperty("tool_use_id", id)
        addProperty("content", text)
    }
}
