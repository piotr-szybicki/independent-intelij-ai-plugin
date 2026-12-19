package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal object OpenAiJson {
    class ToolCall(
        val id: String,
        val name: String,
        val arguments: JsonObject,
    )

    class ToolResult(
        val id: String,
        val text: String,
    )

    class Parts(
        val text: String,
        val calls: List<ToolCall>,
        val results: List<ToolResult>,
    )

    fun split(message: ChatMessage): Parts {
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        val results = mutableListOf<ToolResult>()

        for (block in message.content) {
            if (!block.isJsonObject) continue
            val obj = block.asJsonObject
            when (obj.string("type")) {
                "text" ->
                    textOf(obj.get("text"))?.let {
                        if (text.isNotEmpty()) text.append("\n\n")
                        text.append(it)
                    }

                "tool_use" ->
                    calls.add(
                        ToolCall(obj.string("id"), obj.string("name"), obj.obj("input") ?: JsonObject()),
                    )

                "tool_result" -> results.add(ToolResult(obj.string("tool_use_id"), resultText(obj)))
            }
        }
        return Parts(text.toString(), calls, results)
    }

    fun messageText(element: JsonElement?): String? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonArray) {
            return element.asJsonArray
                .mapNotNull { part -> if (part.isJsonObject) textOf(part.asJsonObject.get("text")) else null }
                .joinToString("\n")
                .ifEmpty { null }
        }
        return textOf(element)
    }

    fun stopReason(
        finishReason: String?,
        content: JsonArray,
    ): String =
        when (finishReason) {
            "length" -> "max_tokens"
            "tool_calls", "function_call" -> "tool_use"
            "content_filter" -> "refusal"
            else ->
                if (content.any { it.isJsonObject && it.asJsonObject.string("type") == "tool_use" }) {
                    "tool_use"
                } else {
                    finishReason ?: "end_turn"
                }
        }

    fun toolUseBlock(
        id: String,
        name: String,
        arguments: JsonElement?,
    ): JsonObject =
        JsonObject().apply {
            addProperty("type", "tool_use")
            addProperty("id", id)
            addProperty("name", name)
            add("input", parseArguments(arguments))
        }

    fun textBlock(text: String): JsonObject =
        JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", text)
        }

    fun textOf(element: JsonElement?): String? =
        element
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.takeIf { it.isNotEmpty() }

    fun JsonObject?.obj(name: String): JsonObject? = this?.get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    fun JsonObject?.array(name: String): JsonArray? = this?.get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    fun JsonObject?.string(name: String): String =
        this
            ?.get(name)
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            .orEmpty()

    fun JsonObject?.int(name: String): Int =
        this
            ?.get(name)
            ?.takeIf { it.isJsonPrimitive }
            ?.runCatching { asInt }
            ?.getOrNull() ?: 0

    private fun resultText(block: JsonObject): String {
        val content = block.get("content") ?: return ""
        return when {
            content.isJsonNull -> ""
            content.isJsonPrimitive -> content.asString
            content.isJsonArray ->
                content.asJsonArray.joinToString("\n") { part ->
                    if (part.isJsonObject) textOf(part.asJsonObject.get("text")).orEmpty() else part.toString()
                }

            else -> content.toString()
        }
    }

    private fun parseArguments(element: JsonElement?): JsonObject {
        if (element == null || element.isJsonNull) return JsonObject()
        if (element.isJsonObject) return element.asJsonObject
        val raw = runCatching { element.asString }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty()) return JsonObject()
        return runCatching { JsonParser.parseString(raw).asJsonObject }.getOrElse { JsonObject() }
    }
}
