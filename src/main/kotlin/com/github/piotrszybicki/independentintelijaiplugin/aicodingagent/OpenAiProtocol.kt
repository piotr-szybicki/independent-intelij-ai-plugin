package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.array
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.int
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.obj
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.split
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.stopReason
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.string
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.textBlock
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.textOf
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.OpenAiJson.toolUseBlock
import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal object OpenAiProtocol {
    fun responsesRequest(
        model: String,
        maxTokens: Int? = null,
        system: String?,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        cacheKey: String? = null,
    ): JsonObject =
        JsonObject().apply {
            addProperty("model", model)
            maxTokens?.let { addProperty("max_output_tokens", it) }
            addCacheKey(cacheKey)
            if (!system.isNullOrEmpty()) addProperty("instructions", system)
            addProperty("store", false)

            val input = JsonArray()
            messages.forEach { appendResponsesMessage(input, it) }
            add("input", input)

            if (tools.isNotEmpty()) {
                add("tools", responsesTools(tools))
            }
        }

    fun parseResponses(root: JsonObject): AICodingAgentTurn {
        val output =
            root.array("output")
                ?: throw AICodingAgentApiException("The response has no output: $root")

        val content = JsonArray()
        for (item in output) {
            if (!item.isJsonObject) continue
            val obj = item.asJsonObject
            when (obj.string("type")) {
                "message" ->
                    obj.array("content")?.forEach { part ->
                        if (!part.isJsonObject) return@forEach
                        val partObj = part.asJsonObject
                        if (partObj.string("type") != "output_text") return@forEach
                        textOf(partObj.get("text"))?.let { content.add(textBlock(it)) }
                    }

                "function_call" ->
                    content.add(
                        toolUseBlock(
                            id = obj.string("call_id").ifEmpty { obj.string("id") },
                            name = obj.string("name"),
                            arguments = obj.get("arguments"),
                        ),
                    )
            }
        }

        val truncated =
            root.string("status") == "incomplete" &&
                root.obj("incomplete_details").string("reason") == "max_output_tokens"

        val usage = root.obj("usage")
        return AICodingAgentTurn(
            content,
            if (truncated) "max_tokens" else stopReason(null, content),
            usage?.let {
                uncached(
                    total = it.int("input_tokens"),
                    cached = it.obj("input_tokens_details").int("cached_tokens"),
                    output = it.int("output_tokens"),
                )
            },
        )
    }

    private fun appendResponsesMessage(
        input: JsonArray,
        message: ChatMessage,
    ) {
        val parts = split(message)
        for (result in parts.results) {
            input.add(
                JsonObject().apply {
                    addProperty("type", "function_call_output")
                    addProperty("call_id", result.id)
                    addProperty("output", result.text)
                },
            )
        }

        if (parts.text.isNotEmpty()) {
            val partType = if (message.role == "assistant") "output_text" else "input_text"
            input.add(
                JsonObject().apply {
                    addProperty("role", message.role)
                    add(
                        "content",
                        JsonArray().apply {
                            add(
                                JsonObject().apply {
                                    addProperty("type", partType)
                                    addProperty("text", parts.text)
                                },
                            )
                        },
                    )
                },
            )
        }

        for (call in parts.calls) {
            input.add(
                JsonObject().apply {
                    addProperty("type", "function_call")
                    addProperty("call_id", call.id)
                    addProperty("name", call.name)
                    addProperty("arguments", call.arguments.toString())
                },
            )
        }
    }

    private fun responsesTools(tools: List<ToolDefinition>): JsonArray =
        JsonArray().apply {
            tools.forEach { tool ->
                add(
                    JsonObject().apply {
                        addProperty("type", "function")
                        addProperty("name", tool.name)
                        addProperty("description", tool.description)
                        add("parameters", tool.input_schema)
                    },
                )
            }
        }

    private fun JsonObject.addCacheKey(cacheKey: String?) {
        if (!cacheKey.isNullOrBlank()) addProperty("prompt_cache_key", cacheKey)
    }

    private fun uncached(
        total: Int,
        cached: Int,
        output: Int,
    ) = AICodingAgentUsage(
        input_tokens = (total - cached).coerceAtLeast(0),
        output_tokens = output,
        cache_read_input_tokens = cached,
    )
}
