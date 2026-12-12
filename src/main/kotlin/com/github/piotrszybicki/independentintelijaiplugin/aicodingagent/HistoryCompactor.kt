package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.intellij.openapi.diagnostic.Logger

internal object HistoryCompactor {
    data class Context(
        val endpoint: AICodingAgentEndpoint,
        val model: String,
        val contextWindowTokens: Int,
        val history: MutableList<ChatMessage>,
        val listener: AICodingAgent.Listener,
        val isCancelled: () -> Boolean,
        val reasoning: ReasoningOptions,
        val conversationId: String,
        val meter: ContextMeter,
        val toolDefinitions: List<ToolDefinition>,
        val system: String,
        val overheadChars: Int,
    )

    private const val SUMMARY_MAX_TOKENS = 4_000
    private val log = Logger.getInstance(HistoryCompactor::class.java)

    fun compact(context: Context) {
        val summarizer =
            HistoryCompaction.Summarizer { messages ->
                if (context.isCancelled()) null else summarize(context, messages)
            }
        HistoryCompaction
            .compact(
                context.history,
                context.contextWindowTokens,
                context.overheadChars,
                context.meter.tokensPerChar,
                summarizer,
            ).takeIf { !it.isEmpty }
            ?.let {
                log.info(
                    "Compacted the conversation: dropped ${it.evicted} tool result(s), " +
                        "summarised ${it.summarizedMessages} message(s), " +
                        "~${it.beforeTokens} tokens -> ~${it.afterTokens}",
                )
                context.meter.invalidateAnchor()
                context.listener.onCompacted(it)
            }
    }

    private fun summarize(
        context: Context,
        messages: List<ChatMessage>,
    ): String? {
        log.info("Summarising ${messages.size} message(s) to make room in the context window")
        val request = messages + ChatMessage.text("user", HistoryCompaction.SUMMARY_REQUEST)
        val turn =
            try {
                AICodingAgentClient.sendMessage(
                    context.endpoint,
                    context.model,
                    SUMMARY_MAX_TOKENS,
                    request,
                    context.toolDefinitions,
                    context.system,
                    context.reasoning,
                    context.conversationId,
                )
            } catch (e: Exception) {
                log.info("Summarising the conversation failed, leaving the history as it is: ${e.message}")
                return null
            }
        turn.usage?.let(context.listener::onUsage)

        return turn.content
            .filter { it.isJsonObject && it.asJsonObject.get("type")?.asString == "text" }
            .joinToString("\n") {
                it.asJsonObject
                    .get("text")
                    ?.asString
                    .orEmpty()
            }.takeIf { it.isNotBlank() }
    }
}
