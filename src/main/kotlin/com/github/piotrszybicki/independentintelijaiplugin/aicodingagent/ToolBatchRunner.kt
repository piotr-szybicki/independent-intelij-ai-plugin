package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelUsageDatabase
import com.github.piotrszybicki.independentintelijaiplugin.logging.ToolCallRecord
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger

internal object ToolBatchRunner {
    data class Overrun(
        val name: String,
        val toolUseId: String,
        val output: String,
        val tokens: Int,
    )

    data class BatchResult(
        val toolResults: JsonArray,
        val overruns: List<Overrun>,
    )

    data class Context(
        val conversationId: String,
        val requestId: String,
        val toolsByName: Map<String, AICodingAgentTool>,
        val listener: AICodingAgent.ToolListener,
        val isCancelled: () -> Boolean,
        val maxToolOutputTokens: Int,
        val checkToolOutputTokens: Boolean,
    )

    private const val CANCELLED_RESULT = "The user cancelled this turn before the tool finished."
    private const val ABANDONED_RESULT = "This tool never ran: the turn ended with an error before it started."
    private val log = Logger.getInstance(ToolBatchRunner::class.java)

    fun execute(
        context: Context,
        toolUseBlocks: List<JsonElement>,
    ): BatchResult {
        val toolResults = JsonArray()
        val overruns = mutableListOf<Overrun>()

        for ((ordinal, block) in toolUseBlocks.withIndex()) {
            val obj = block.asJsonObject
            val toolName = obj.get("name")?.asString.orEmpty()
            val toolUseId = obj.get("id")?.asString.orEmpty()
            val input = obj.getAsJsonObject("input") ?: JsonObject()
            val call = AICodingAgent.ToolCallId(context.requestId, toolUseId)

            val startedAt = System.currentTimeMillis()
            val (initialOutcome, resultText) = invokeTool(context, call, toolName, input)
            val elapsed = System.currentTimeMillis() - startedAt

            val resultTokens = TokenCounter.count(resultText)
            val outcome =
                evaluateOutcome(context, initialOutcome, toolName, toolUseId, resultText, resultTokens, overruns)

            context.listener.onToolCall(call, toolName, input, resultText, outcome)
            recordCall(
                context,
                ExecutedCall(ordinal, toolUseId, toolName, input, resultText, outcome, resultTokens, elapsed),
            )

            val wireContent =
                if (outcome == AICodingAgent.ToolOutcome.TOO_LARGE) {
                    withheldResult(resultTokens, context.maxToolOutputTokens)
                } else {
                    resultText
                }
            toolResults.add(toolResultObject(toolUseId, wireContent))
        }

        return BatchResult(toolResults, overruns)
    }

    fun answerDanglingToolUse(history: MutableList<ChatMessage>) {
        val last = history.lastOrNull() ?: return
        if (last.role != "assistant") return

        val unanswered =
            last.content.filter {
                it.isJsonObject && it.asJsonObject.get("type")?.asString == "tool_use"
            }
        if (unanswered.isEmpty()) return

        val results = JsonArray()
        for (block in unanswered) {
            val id =
                block.asJsonObject
                    .get("id")
                    ?.asString
                    .orEmpty()
            results.add(toolResultObject(id, ABANDONED_RESULT))
        }
        log.info("Answering ${results.size()} tool call(s) left dangling by a turn that did not finish")
        history.add(ChatMessage("user", results))
    }

    private fun invokeTool(
        context: Context,
        call: AICodingAgent.ToolCallId,
        toolName: String,
        input: JsonObject,
    ): Pair<AICodingAgent.ToolOutcome, String> {
        if (context.isCancelled()) {
            return AICodingAgent.ToolOutcome.CANCELLED to CANCELLED_RESULT
        }
        val interruptible = context.toolsByName[toolName]?.interruptible ?: true
        context.listener.onToolStarted(call, toolName, input, interruptible)
        return runCatching {
            val tool = context.toolsByName[toolName] ?: throw AICodingAgentApiException("Unknown tool: $toolName")
            val execContext = ToolExecutionContext(context.conversationId, context.requestId, call.toolUseId)
            AICodingAgent.ToolOutcome.OK to tool.execute(input, execContext)
        }.getOrElse { e ->
            log.info("Tool '$toolName' failed: ${e.message}")
            if (context.isCancelled()) {
                AICodingAgent.ToolOutcome.CANCELLED to CANCELLED_RESULT
            } else {
                AICodingAgent.ToolOutcome.FAILED to "Error: ${e.message}"
            }
        }
    }

    private fun evaluateOutcome(
        context: Context,
        initialOutcome: AICodingAgent.ToolOutcome,
        toolName: String,
        toolUseId: String,
        resultText: String,
        resultTokens: Int,
        overruns: MutableList<Overrun>,
    ): AICodingAgent.ToolOutcome {
        val produced =
            initialOutcome == AICodingAgent.ToolOutcome.OK || initialOutcome == AICodingAgent.ToolOutcome.FAILED
        if (context.checkToolOutputTokens && produced && resultTokens > context.maxToolOutputTokens) {
            log.info(
                "Tool '$toolName' returned $resultTokens tokens, over the " +
                    "${context.maxToolOutputTokens}-token limit: withholding it",
            )
            overruns += Overrun(toolName, toolUseId, resultText, resultTokens)
            return AICodingAgent.ToolOutcome.TOO_LARGE
        }
        return initialOutcome
    }

    private data class ExecutedCall(
        val ordinal: Int,
        val toolUseId: String,
        val toolName: String,
        val input: JsonObject,
        val resultText: String,
        val outcome: AICodingAgent.ToolOutcome,
        val resultTokens: Int,
        val elapsed: Long,
    )

    private fun recordCall(
        context: Context,
        executed: ExecutedCall,
    ) {
        val arguments = executed.input.toString()
        ModelUsageDatabase.recordToolCall(
            ToolCallRecord(
                conversationId = context.conversationId,
                requestId = context.requestId,
                ordinal = executed.ordinal,
                toolUseId = executed.toolUseId,
                toolName = executed.toolName,
                arguments = arguments,
                result = executed.resultText,
                outcome = executed.outcome.name,
                argumentTokens = TokenCounter.count(arguments),
                resultTokens = executed.resultTokens,
                durationMillis = executed.elapsed,
            ),
        )
    }

    private fun toolResultObject(
        toolUseId: String,
        content: String,
    ): JsonObject =
        JsonObject().apply {
            addProperty("type", "tool_result")
            addProperty("tool_use_id", toolUseId)
            addProperty("content", content)
        }

    private fun withheldResult(
        tokens: Int,
        limit: Int,
    ): String =
        "This tool ran, but its output was not sent: it came to $tokens tokens, over the " +
            "$limit-token limit on a single tool result. The user has seen the output in the " +
            "IDE; you have not. Ask for less of it next time -- a narrower path, a line range, " +
            "a stricter filter -- rather than repeating the call as it was."
}
