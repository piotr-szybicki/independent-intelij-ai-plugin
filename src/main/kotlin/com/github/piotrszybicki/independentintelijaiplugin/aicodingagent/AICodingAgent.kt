package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger

class AICodingAgent(
    private val tools: () -> List<AICodingAgentTool>,
    private val environment: () -> String = { "" },
    private val skills: () -> String = { "" },
    private val prompt: () -> String = { "" },
) {
    enum class ToolOutcome { OK, FAILED, CANCELLED, TOO_LARGE }

    data class ToolCallId(
        val requestId: String,
        val toolUseId: String,
    )

    interface Listener :
        ResponseListener,
        ToolListener,
        LimitListener

    interface ResponseListener {
        fun onAssistantText(text: String)

        fun onThinking(summary: String) {}

        fun onUsage(usage: AICodingAgentUsage) {}

        fun onContext(
            usedTokens: Int,
            windowTokens: Int,
        ) {}
    }

    interface ToolListener {
        fun onToolCall(
            call: ToolCallId,
            name: String,
            input: JsonObject,
            result: String,
            outcome: ToolOutcome,
        )

        fun onToolStarted(
            call: ToolCallId,
            name: String,
            input: JsonObject,
            interruptible: Boolean,
        ) {}

        fun onToolOutputTooLarge(
            name: String,
            toolUseId: String,
            output: String,
            tokens: Int,
            limit: Int,
        ) {}
    }

    interface LimitListener {
        fun onMaxTokens(
            limit: Int,
            suggested: Int,
        ): Int?

        fun onMaxIterations(used: Int): Boolean = false

        fun onCompacted(result: HistoryCompaction.Result) {}
    }

    private data class ModelStep(
        val requestId: String,
        val truncated: Boolean,
        val droppedToolUse: Boolean,
        val toolUseBlocks: List<JsonElement>,
    )

    private data class RunSession(
        val endpoint: AICodingAgentEndpoint,
        val model: String,
        val maxIterations: Int,
        val contextWindowTokens: Int,
        val history: MutableList<ChatMessage>,
        val listener: Listener,
        val isCancelled: () -> Boolean,
        val reasoning: ReasoningOptions,
        val conversationId: String,
        val maxToolOutputTokens: Int,
        val checkToolOutputTokens: Boolean,
        val meter: ContextMeter,
        val toolsByName: Map<String, AICodingAgentTool>,
        val toolDefinitions: List<ToolDefinition>,
        val system: String,
        val overheadChars: Int,
        var tokenCap: Int,
    ) {
        var budget: Int = maxIterations
        var used: Int = 0

        fun reportContext() = listener.onContext(meter.estimate(history, overheadChars), contextWindowTokens)

        fun toolContext(requestId: String): ToolBatchRunner.Context =
            ToolBatchRunner.Context(
                conversationId = conversationId,
                requestId = requestId,
                toolsByName = toolsByName,
                listener = listener,
                isCancelled = isCancelled,
                maxToolOutputTokens = maxToolOutputTokens,
                checkToolOutputTokens = checkToolOutputTokens,
            )
    }

    private val log = Logger.getInstance(AICodingAgent::class.java)

    fun run(
        endpoint: AICodingAgentEndpoint,
        model: String,
        maxTokens: Int,
        maxIterations: Int,
        contextWindowTokens: Int,
        history: MutableList<ChatMessage>,
        listener: Listener,
        isCancelled: () -> Boolean = { false },
        reasoning: ReasoningOptions = ReasoningOptions.PROVIDER_DEFAULT,
        conversationId: String = "",
        maxToolOutputTokens: Int = 500,
        checkToolOutputTokens: Boolean = true,
        meter: ContextMeter = ContextMeter(),
        agentPrompt: String = "",
    ) {
        val available = tools()
        val toolDefinitions = available.map { it.toDefinition() }
        val system = systemPrompt(agentPrompt)
        val session =
            RunSession(
                endpoint = endpoint,
                model = model,
                maxIterations = maxIterations,
                contextWindowTokens = contextWindowTokens,
                history = history,
                listener = listener,
                isCancelled = isCancelled,
                reasoning = reasoning,
                conversationId = conversationId,
                maxToolOutputTokens = maxToolOutputTokens,
                checkToolOutputTokens = checkToolOutputTokens,
                meter = meter,
                toolsByName = available.associateBy { it.name },
                toolDefinitions = toolDefinitions,
                system = system,
                overheadChars = HistoryCompaction.overheadChars(system, toolDefinitions),
                tokenCap = maxTokens,
            )

        try {
            while (true) {
                if (!acquireIteration(session)) return
                compactHistory(session)
                if (session.isCancelled()) return

                val step = executeModelStep(session)
                if (step.toolUseBlocks.isEmpty()) {
                    if (!continueAfterTruncation(session, step)) return
                    continue
                }

                val batch = ToolBatchRunner.execute(session.toolContext(step.requestId), step.toolUseBlocks)
                session.history.add(ChatMessage("user", batch.toolResults))
                session.reportContext()
                if (batch.overruns.isNotEmpty()) {
                    batch.overruns.forEach {
                        listener.onToolOutputTooLarge(it.name, it.toolUseId, it.output, it.tokens, maxToolOutputTokens)
                    }
                    return
                }
            }
        } finally {
            ToolBatchRunner.answerDanglingToolUse(history)
        }
    }

    private fun acquireIteration(session: RunSession): Boolean {
        if (session.used >= session.budget) {
            log.info("AICodingAgent reached the ${session.budget} tool-call iteration cap")
            if (!session.listener.onMaxIterations(session.used)) return false
            session.budget += session.maxIterations
        }
        session.used++
        return true
    }

    private fun compactHistory(session: RunSession) {
        val summarizer =
            HistoryCompaction.Summarizer { messages ->
                if (session.isCancelled()) null else summarize(session, messages)
            }
        HistoryCompaction
            .compact(
                session.history,
                session.contextWindowTokens,
                session.overheadChars,
                session.meter.tokensPerChar,
                summarizer,
            ).takeIf { !it.isEmpty }
            ?.let {
                log.info(
                    "Compacted the conversation: dropped ${it.evicted} tool result(s), " +
                        "summarised ${it.summarizedMessages} message(s), " +
                        "~${it.beforeTokens} tokens -> ~${it.afterTokens}",
                )
                session.meter.invalidateAnchor()
                session.listener.onCompacted(it)
            }
        session.reportContext()
    }

    private fun executeModelStep(session: RunSession): ModelStep {
        val sentMessages = session.history.size
        val sentChars = MessageChars.of(session.history) + session.overheadChars
        val turn =
            AICodingAgentClient.sendMessage(
                session.endpoint,
                session.model,
                session.tokenCap,
                session.history,
                session.toolDefinitions,
                session.system,
                session.reasoning,
                session.conversationId,
            )
        turn.usage?.let(session.listener::onUsage)

        val truncated = turn.stopReason == "max_tokens"
        val content = if (truncated) withoutTrailingToolUse(turn.content) else turn.content
        val droppedToolUse = content.size() < turn.content.size()
        if (content.size() > 0) {
            session.history.add(ChatMessage("assistant", content))
        }

        turn.usage?.let {
            session.meter.observe(
                promptTokens = it.promptTokens,
                outputTokens = it.output_tokens,
                promptChars = sentChars,
                coveredMessages = if (content.size() > 0) sentMessages + 1 else sentMessages,
            )
            session.reportContext()
        }

        emitAssistantBlocks(content, session.listener)
        val toolUseBlocks = content.filter { it.asJsonObject.get("type")?.asString == "tool_use" }
        return ModelStep(turn.requestId, truncated, droppedToolUse, toolUseBlocks)
    }

    private fun emitAssistantBlocks(
        content: JsonArray,
        listener: ResponseListener,
    ) {
        for (block in content) {
            val obj = block.asJsonObject
            when (obj.get("type")?.asString) {
                "text" -> listener.onAssistantText(obj.get("text")?.asString.orEmpty())
                "thinking" ->
                    obj
                        .get("thinking")
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asString
                        ?.takeIf { it.isNotBlank() }
                        ?.let(listener::onThinking)
            }
        }
    }

    private fun continueAfterTruncation(
        session: RunSession,
        step: ModelStep,
    ): Boolean {
        if (!step.truncated) return false
        val suggested =
            if (session.tokenCap >= MAX_TOKENS_CEILING) {
                session.tokenCap
            } else {
                (session.tokenCap * 2).coerceAtMost(MAX_TOKENS_CEILING)
            }
        val next = session.listener.onMaxTokens(session.tokenCap, suggested)?.takeIf { it > 0 } ?: return false
        session.tokenCap = next
        session.history.add(
            ChatMessage.text("user", if (step.droppedToolUse) RETRY_TOOL_CALL_PROMPT else CONTINUE_PROMPT),
        )
        return true
    }

    private fun summarize(
        session: RunSession,
        messages: List<ChatMessage>,
    ): String? {
        log.info("Summarising ${messages.size} message(s) to make room in the context window")
        val request = messages + ChatMessage.text("user", HistoryCompaction.SUMMARY_REQUEST)
        val turn =
            try {
                AICodingAgentClient.sendMessage(
                    session.endpoint,
                    session.model,
                    SUMMARY_MAX_TOKENS,
                    request,
                    session.toolDefinitions,
                    session.system,
                    session.reasoning,
                    session.conversationId,
                )
            } catch (e: Exception) {
                log.info("Summarising the conversation failed, leaving the history as it is: ${e.message}")
                return null
            }
        turn.usage?.let(session.listener::onUsage)

        return turn.content
            .filter { it.isJsonObject && it.asJsonObject.get("type")?.asString == "text" }
            .joinToString("\n") {
                it.asJsonObject
                    .get("text")
                    ?.asString
                    .orEmpty()
            }.takeIf { it.isNotBlank() }
    }

    private fun systemPrompt(agentPrompt: String): String {
        val parts = mutableListOf(prompt())
        runCatching { environment() }
            .getOrDefault("")
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.let { parts.add(it) }
        agentPrompt.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        runCatching { skills() }
            .getOrDefault("")
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.let { parts.add(it) }
        return parts.joinToString("\n\n")
    }

    private fun withoutTrailingToolUse(content: JsonArray): JsonArray {
        val last = content.lastOrNull()?.asJsonObject ?: return content
        if (last.get("type")?.asString != "tool_use") return content

        val trimmed = JsonArray()
        for (i in 0 until content.size() - 1) trimmed.add(content[i])
        return trimmed
    }

    companion object {
        const val MAX_TOKENS_CEILING = 12_000
        private const val SUMMARY_MAX_TOKENS = 4_000

        private const val CONTINUE_PROMPT =
            "Your previous response was cut off because it hit the output token limit. " +
                "Continue from exactly where you stopped -- do not repeat what you already wrote " +
                "and do not start over."

        private const val RETRY_TOOL_CALL_PROMPT =
            "Your previous response was cut off because it hit the output token limit, part-way " +
                "through a tool call. The call was discarded and never ran. Make it again, picking " +
                "up from any text you had already written -- do not repeat that text."
    }
}
