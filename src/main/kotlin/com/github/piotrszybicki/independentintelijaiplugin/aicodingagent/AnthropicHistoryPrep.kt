package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelTrafficLog
import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal object AnthropicHistoryPrep {
    private val LOG = ModelTrafficLog

    private const val ORPHANED_RESULT =
        "This tool call was interrupted and never ran. Nothing it would have done has happened. " +
            "Call it again if you still need it."

    private const val LOOKBACK_BLOCKS = 15
    private val CACHEABLE_BLOCK_TYPES = setOf("text", "tool_use", "tool_result", "image", "document")
    private const val ONE_HOUR = "1h"
    private const val FIVE_MINUTES = "5m"
    private const val SYSTEM_TTL = ONE_HOUR
    private const val LOOKBACK_TTL = ONE_HOUR
    private const val TAIL_TTL = FIVE_MINUTES

    fun withOrphanedToolUsesAnswered(messages: List<ChatMessage>): List<ChatMessage> {
        val repaired = mutableListOf<ChatMessage>()
        var i = 0
        while (i < messages.size) {
            val message = messages[i]
            repaired.add(message)

            val pending = toolUseIds(message)
            val next = messages.getOrNull(i + 1)
            val answered = if (next != null && next.role == "user") toolResultIds(next) else emptySet()
            val missing = pending - answered
            if (missing.isEmpty()) {
                i++
                continue
            }

            LOG.info("Answering ${missing.size} unanswered tool_use block(s) in message $i: $missing")
            val content = JsonArray()
            missing.forEach { id ->
                content.add(
                    JsonObject().apply {
                        addProperty("type", "tool_result")
                        addProperty("tool_use_id", id)
                        addProperty("content", ORPHANED_RESULT)
                    },
                )
            }

            if (next != null && next.role == "user") {
                next.content.forEach { content.add(it) }
                repaired.add(ChatMessage("user", content))
                i += 2
            } else {
                repaired.add(ChatMessage("user", content))
                i++
            }
        }
        return repaired
    }

    fun systemBlocks(system: String?): JsonArray? {
        if (system.isNullOrEmpty()) return null
        val block =
            JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", system)
                add("cache_control", ephemeral(SYSTEM_TTL))
            }
        return JsonArray().apply { add(block) }
    }

    fun withCacheBreakpoints(messages: List<ChatMessage>): List<ChatMessage> {
        if (messages.isEmpty()) return messages

        val tail = messages.indices.lastOrNull { markableBlock(messages[it]) >= 0 } ?: return messages
        val marked = mutableMapOf(tail to TAIL_TTL)

        var blocks = 0
        for (i in tail downTo 0) {
            blocks += messages[i].content.size()
            if (i < tail && blocks >= LOOKBACK_BLOCKS && markableBlock(messages[i]) >= 0) {
                marked[i] = LOOKBACK_TTL
                break
            }
        }

        return messages.mapIndexed { i, message ->
            marked[i]?.let { withBreakpoint(message, it) } ?: message
        }
    }

    private fun toolUseIds(message: ChatMessage): Set<String> {
        if (message.role != "assistant") return emptySet()
        val ids = linkedSetOf<String>()
        for (block in message.content) {
            if (!block.isJsonObject) continue
            val obj = block.asJsonObject
            if (obj.get("type")?.asString != "tool_use") continue
            obj
                .get("id")
                ?.asString
                ?.takeIf { it.isNotEmpty() }
                ?.let { ids.add(it) }
        }
        return ids
    }

    private fun toolResultIds(message: ChatMessage): Set<String> {
        val ids = mutableSetOf<String>()
        for (block in message.content) {
            if (!block.isJsonObject) continue
            val obj = block.asJsonObject
            if (obj.get("type")?.asString != "tool_result") continue
            obj.get("tool_use_id")?.asString?.let { ids.add(it) }
        }
        return ids
    }

    private fun ephemeral(ttl: String): JsonObject =
        JsonObject().apply {
            addProperty("type", "ephemeral")
            addProperty("ttl", ttl)
        }

    private fun markableBlock(message: ChatMessage): Int {
        val content = message.content
        for (i in content.size() - 1 downTo 0) {
            val block = content[i]
            if (!block.isJsonObject) continue
            if (block.asJsonObject.get("type")?.asString in CACHEABLE_BLOCK_TYPES) return i
        }
        return -1
    }

    private fun withBreakpoint(
        message: ChatMessage,
        ttl: String,
    ): ChatMessage {
        val at = markableBlock(message)
        if (at < 0) return message

        val content = message.content
        val copy = JsonArray()
        for (i in 0 until content.size()) {
            copy.add(
                if (i == at) {
                    content[i].deepCopy().asJsonObject.apply { add("cache_control", ephemeral(ttl)) }
                } else {
                    content[i]
                },
            )
        }
        return ChatMessage(message.role, copy)
    }
}
