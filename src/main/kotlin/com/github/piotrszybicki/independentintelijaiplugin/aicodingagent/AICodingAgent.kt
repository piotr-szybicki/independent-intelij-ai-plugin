package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger

class AICodingAgent(
    private val tools: () -> List<AICodingAgentTool>,
    private val skills: () -> String = { "" },
    private val prompt: () -> String = { "" },
) {
    enum class ToolOutcome { OK, FAILED, CANCELLED }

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
            overTokenLimit: Boolean = false,
        )

        fun onToolStarted(
            call: ToolCallId,
            name: String,
            input: JsonObject,
            interruptible: Boolean,
        ) {}
    }

    interface LimitListener {
        fun onMaxIterations(used: Int): Boolean = false

        fun onCompacted(result: HistoryCompaction.Result) {}
    }

    private data class ModelStep(
        val requestId: String,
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

        fun compactionContext(): HistoryCompactor.Context =
            HistoryCompactor.Context(
                endpoint = endpoint,
                model = model,
                contextWindowTokens = contextWindowTokens,
                history = history,
                listener = listener,
                isCancelled = isCancelled,
                reasoning = reasoning,
                conversationId = conversationId,
                meter = meter,
                toolDefinitions = toolDefinitions,
                system = system,
                overheadChars = overheadChars,
            )
    }

    private val log = Logger.getInstance(AICodingAgent::class.java)

    fun run(
        endpoint: AICodingAgentEndpoint,
        model: String,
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
            )

        try {
            while (true) {
                if (!acquireIteration(session)) return
                HistoryCompactor.compact(session.compactionContext())
                session.reportContext()
                if (session.isCancelled()) return

                val step = executeModelStep(session)
                if (step.toolUseBlocks.isEmpty()) return

                val toolResults = ToolBatchRunner.execute(session.toolContext(step.requestId), step.toolUseBlocks)
                session.history.add(ChatMessage("user", toolResults))
                session.reportContext()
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

    private fun executeModelStep(session: RunSession): ModelStep {
        val sentMessages = session.history.size
        val sentChars = MessageChars.of(session.history) + session.overheadChars
        val turn =
            AICodingAgentClient.sendMessage(
                endpoint = session.endpoint,
                model = session.model,
                messages = session.history,
                tools = session.toolDefinitions,
                system = session.system,
                reasoning = session.reasoning,
                conversationId = session.conversationId,
            )
        turn.usage?.let(session.listener::onUsage)

        val content = if (turn.stopReason == "max_tokens") withoutTrailingToolUse(turn.content) else turn.content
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
        return ModelStep(turn.requestId, toolUseBlocks)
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

    private fun systemPrompt(agentPrompt: String): String {
        val parts = mutableListOf(prompt())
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
}
