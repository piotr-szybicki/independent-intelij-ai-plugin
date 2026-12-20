package com.github.piotrszybicki.independentintelijaiplugin.logging

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolExecutionContext
import com.github.piotrszybicki.independentintelijaiplugin.settings.TempoConfig
import com.google.gson.Gson
import com.intellij.openapi.diagnostic.Logger
import java.util.concurrent.ConcurrentHashMap

object TempoTraceExporter {
    private val fallback = Logger.getInstance(TempoTraceExporter::class.java)
    private val gson = Gson()
    private val pendingModelSpans = ConcurrentHashMap<String, PendingModelSpan>()
    private val unpricedWarned = ConcurrentHashMap.newKeySet<String>()

    private const val UNASSIGNED = "unassigned"
    private const val MAX_ATTRIBUTE_CHARS = 250_000

    private data class PendingModelSpan(
        val conversationId: String,
        val requestId: String,
        val protocol: String,
        val url: String,
        val model: String,
        val requestBody: String,
        val startedAtMillis: Long,
        @Volatile var finishedAtMillis: Long = startedAtMillis,
        @Volatile var responseId: String = "",
        @Volatile var statusCode: Int? = null,
        @Volatile var responseBody: String = "",
        @Volatile var responseHeaders: String = "",
        @Volatile var error: String = "",
        @Volatile var inputTokens: Int? = null,
        @Volatile var cacheWriteTokens: Int? = null,
        @Volatile var cacheReadTokens: Int? = null,
        @Volatile var totalInputTokens: Int? = null,
        @Volatile var outputTokens: Int? = null,
        @Volatile var cacheHitRate: Double? = null,
        @Volatile var costUsd: String? = null,
    ) {
        fun toSpan(): OtlpSpan {
            val isError = error.isNotBlank() || (statusCode != null && statusCode !in 200..299)
            val spanName = if (model.isNotBlank()) "gen_ai.chat $model" else "gen_ai.chat"
            val rootId = TempoConversationRegistry.rootConversationId(conversationId)
            return OtlpSpan(
                traceId = OtlpTracePayload.traceIdFrom(rootId),
                spanId = modelSpanId(requestId),
                parentSpanId = TempoConversationRegistry.spanId(conversationId),
                name = spanName,
                kind = OtlpTracePayload.SPAN_KIND_CLIENT,
                startTimeUnixNano = OtlpTracePayload.millisToNanos(startedAtMillis),
                endTimeUnixNano = OtlpTracePayload.millisToNanos(finishedAtMillis),
                attributes = buildAttributes(),
                statusCode = if (isError) OtlpTracePayload.STATUS_CODE_ERROR else OtlpTracePayload.STATUS_CODE_OK,
                statusMessage = if (isError) error.take(500) else "",
                serviceName = TempoConversationRegistry.serviceNameFor(conversationId),
            )
        }

        private fun buildAttributes(): Map<String, Any?> {
            val attrs = linkedMapOf<String, Any?>()
            attrs["conversation.id"] = conversationId
            attrs["request.id"] = requestId
            if (responseId.isNotBlank()) attrs["response.id"] = responseId
            attrs["gen_ai.system"] = protocol.lowercase()
            attrs["ai.protocol"] = protocol
            attrs["gen_ai.request.model"] = model
            attrs["url.full"] = url
            statusCode?.let { attrs["http.response.status_code"] = it }
            addUsageAttributes(attrs)
            addPayloadAttributes(attrs)
            return attrs
        }

        private fun addUsageAttributes(attrs: MutableMap<String, Any?>) {
            inputTokens?.let { attrs["gen_ai.usage.input_tokens"] = it }
            cacheWriteTokens?.let { attrs["gen_ai.usage.cache_creation_input_tokens"] = it }
            cacheReadTokens?.let { attrs["gen_ai.usage.cache_read_input_tokens"] = it }
            totalInputTokens?.let { attrs["gen_ai.usage.total_input_tokens"] = it }
            outputTokens?.let { attrs["gen_ai.usage.output_tokens"] = it }
            cacheHitRate?.let { attrs["gen_ai.usage.cache_hit_rate"] = it }
            costUsd?.let { attrs["gen_ai.usage.cost_usd"] = it }
        }

        private fun addPayloadAttributes(attrs: MutableMap<String, Any?>) {
            attrs["request.body"] = truncated(requestBody)
            if (responseBody.isNotBlank()) attrs["response.body"] = truncated(responseBody)
            if (responseHeaders.isNotBlank()) attrs["response.headers"] = truncated(responseHeaders)
            if (error.isNotBlank()) attrs["error.message"] = truncated(error)
        }
    }

    fun registerConversation(
        conversationId: String,
        parentChatId: String? = null,
        agentName: String? = null,
        startedAtMillis: Long = System.currentTimeMillis(),
    ) = TempoConversationRegistry.register(conversationId, parentChatId, agentName, startedAtMillis)

    fun onSwitchingConversation(
        previousId: String?,
        nextId: String?,
    ) = TempoConversationRegistry.onSwitching(previousId, nextId)

    fun endConversation(conversationId: String) = TempoConversationRegistry.end(conversationId)

    fun endSubAgentIfActive(conversationId: String) = TempoConversationRegistry.endIfSubAgent(conversationId)

    fun recordRequest(
        conversationId: String,
        requestId: String,
        protocol: String,
        url: String,
        model: String,
        body: String,
    ) {
        if (requestId.isBlank() || !TempoSpanSender.isEnabled()) return
        val convId = normalizeConversationId(conversationId)
        val startedAt = System.currentTimeMillis()
        TempoConversationRegistry.recordRequest(convId, startedAt)
        pendingModelSpans[requestId] =
            PendingModelSpan(
                conversationId = convId,
                requestId = requestId,
                protocol = protocol,
                url = url,
                model = model,
                requestBody = body,
                startedAtMillis = startedAt,
            )
    }

    fun recordResponse(
        conversationId: String,
        requestId: String,
        responseId: String,
        statusCode: Int,
        durationMillis: Long,
        body: String,
        headers: Map<String, List<String>>,
    ) {
        if (requestId.isBlank()) return
        val pending = pendingOrCreate(conversationId, requestId, durationMillis) ?: return
        pending.responseId = responseId
        pending.statusCode = statusCode
        pending.responseBody = body
        pending.responseHeaders = gson.toJson(headers)
        pending.finishedAtMillis = pending.startedAtMillis + maxOf(0L, durationMillis)
        TempoConversationRegistry.touch(pending.conversationId, pending.finishedAtMillis, statusCode !in 200..299)
    }

    fun recordFailure(
        conversationId: String,
        requestId: String,
        durationMillis: Long,
        error: String,
    ) {
        if (requestId.isBlank()) return
        val pending =
            pendingModelSpans.remove(requestId)
                ?: createFallbackSpan(conversationId, requestId, durationMillis)
                ?: return
        pending.error = error
        pending.finishedAtMillis = pending.startedAtMillis + maxOf(0L, durationMillis)
        TempoConversationRegistry.touch(pending.conversationId, pending.finishedAtMillis, isError = true)
        TempoSpanSender.submitSpan(pending.toSpan())
    }

    fun recordUsage(
        requestId: String,
        model: String,
        inputTokens: Int,
        cacheWriteTokens: Int,
        cacheReadTokens: Int,
        outputTokens: Int,
    ) {
        if (requestId.isBlank()) return
        val total = inputTokens + cacheWriteTokens + cacheReadTokens
        val hitRate = if (total > 0) cacheReadTokens.toDouble() / total else null
        val cost = ModelPricing.costUsd(model, inputTokens, cacheWriteTokens, cacheReadTokens, outputTokens)
        if (cost == null) reportUnpriced(model)

        val pending = pendingModelSpans.remove(requestId) ?: return
        pending.inputTokens = inputTokens
        pending.cacheWriteTokens = cacheWriteTokens
        pending.cacheReadTokens = cacheReadTokens
        pending.totalInputTokens = total
        pending.outputTokens = outputTokens
        pending.cacheHitRate = hitRate
        pending.costUsd = cost?.toPlainString()
        TempoConversationRegistry.recordUsage(pending.conversationId, total, outputTokens, cost)
        TempoSpanSender.submitSpan(pending.toSpan())
    }

    fun finishRequest(requestId: String) {
        if (requestId.isBlank()) return
        val pending = pendingModelSpans.remove(requestId) ?: return
        TempoSpanSender.submitSpan(pending.toSpan())
    }

    fun recordToolCall(record: ToolCallRecord) {
        if (record.requestId.isBlank() || !TempoSpanSender.isEnabled()) return
        val convId = normalizeConversationId(record.conversationId)
        val finishedAt = System.currentTimeMillis()
        val startedAt = finishedAt - maxOf(0L, record.durationMillis)
        val isError = record.outcome.equals("FAILED", ignoreCase = true)
        TempoConversationRegistry.recordToolCall(convId, startedAt, finishedAt, isError)

        val attrs = linkedMapOf<String, Any?>()
        attrs["conversation.id"] = convId
        attrs["request.id"] = record.requestId
        if (record.toolUseId.isNotBlank()) attrs["tool.use_id"] = record.toolUseId
        attrs["tool.name"] = record.toolName
        attrs["tool.ordinal"] = record.ordinal
        attrs["tool.outcome"] = record.outcome
        attrs["tool.arguments"] = truncated(record.arguments)
        attrs["tool.result"] = truncated(record.result)
        attrs["tool.argument_tokens"] = record.argumentTokens
        attrs["tool.result_tokens"] = record.resultTokens

        val rootId = TempoConversationRegistry.rootConversationId(convId)
        TempoSpanSender.submitSpan(
            OtlpSpan(
                traceId = OtlpTracePayload.traceIdFrom(rootId),
                spanId = toolSpanId(record.requestId, record.toolUseId, record.ordinal),
                parentSpanId = modelSpanId(record.requestId),
                name = "tool.${record.toolName.ifBlank { "unknown" }}",
                kind = OtlpTracePayload.SPAN_KIND_INTERNAL,
                startTimeUnixNano = OtlpTracePayload.millisToNanos(startedAt),
                endTimeUnixNano = OtlpTracePayload.millisToNanos(finishedAt),
                attributes = attrs,
                statusCode = if (isError) OtlpTracePayload.STATUS_CODE_ERROR else OtlpTracePayload.STATUS_CODE_OK,
                statusMessage = if (isError) record.result.take(500) else "",
                serviceName = TempoConversationRegistry.serviceNameFor(convId),
            ),
        )
    }

    fun recordTavilyCall(
        context: ToolExecutionContext,
        query: String,
        status: Int?,
        durationMillis: Long,
        error: String?,
        responseBody: String?,
    ) {
        if (!TempoSpanSender.isEnabled()) return
        val convId = normalizeConversationId(context.conversationId)
        val finishedAt = System.currentTimeMillis()
        val startedAt = finishedAt - maxOf(0L, durationMillis)
        val isError = !error.isNullOrBlank() || (status != null && status !in 200..299)
        TempoConversationRegistry.touch(convId, finishedAt, isError)
        val parentSpanId =
            when {
                context.requestId.isNotBlank() && context.toolUseId.isNotBlank() ->
                    toolSpanId(context.requestId, context.toolUseId, 0)
                context.requestId.isNotBlank() -> modelSpanId(context.requestId)
                else -> TempoConversationRegistry.spanId(convId)
            }

        val attrs = linkedMapOf<String, Any?>()
        attrs["conversation.id"] = convId
        if (context.requestId.isNotBlank()) attrs["request.id"] = context.requestId
        if (context.toolUseId.isNotBlank()) attrs["tool.use_id"] = context.toolUseId
        attrs["tavily.query"] = query
        attrs["tavily.search_depth"] = "basic"
        attrs["tavily.max_results"] = 5
        status?.let { attrs["http.response.status_code"] = it }
        responseBody?.let { attrs["tavily.response_body"] = truncated(it) }
        error?.let { attrs["error.message"] = it }

        val rootId = TempoConversationRegistry.rootConversationId(convId)
        TempoSpanSender.submitSpan(
            OtlpSpan(
                traceId = OtlpTracePayload.traceIdFrom(rootId),
                spanId = OtlpTracePayload.randomSpanId(),
                parentSpanId = parentSpanId,
                name = "tavily.search",
                kind = OtlpTracePayload.SPAN_KIND_CLIENT,
                startTimeUnixNano = OtlpTracePayload.millisToNanos(startedAt),
                endTimeUnixNano = OtlpTracePayload.millisToNanos(finishedAt),
                attributes = attrs,
                statusCode = if (isError) OtlpTracePayload.STATUS_CODE_ERROR else OtlpTracePayload.STATUS_CODE_OK,
                statusMessage = if (isError) error.orEmpty().take(500) else "",
                serviceName = TempoConversationRegistry.serviceNameFor(convId),
            ),
        )
    }

    fun test(
        url: String,
        serviceName: String = TempoConfig.DEFAULT_SERVICE_NAME,
    ): String = TempoSpanSender.test(url, serviceName)

    private fun pendingOrCreate(
        conversationId: String,
        requestId: String,
        durationMillis: Long,
    ): PendingModelSpan? =
        pendingModelSpans[requestId]
            ?: createFallbackSpan(conversationId, requestId, durationMillis)
                ?.also { pendingModelSpans[requestId] = it }

    private fun createFallbackSpan(
        conversationId: String,
        requestId: String,
        durationMillis: Long,
    ): PendingModelSpan? {
        if (!TempoSpanSender.isEnabled()) return null
        val finished = System.currentTimeMillis()
        return PendingModelSpan(
            conversationId = normalizeConversationId(conversationId),
            requestId = requestId,
            protocol = "",
            url = "",
            model = "",
            requestBody = "",
            startedAtMillis = finished - durationMillis,
        )
    }

    private fun reportUnpriced(model: String) {
        if (!unpricedWarned.add(model)) return
        fallback.info(
            "No price is configured for '$model', so Tempo spans record no cost. " +
                "Priced models: ${ModelPricing.pricedModels().joinToString(", ")}",
        )
    }

    private fun normalizeConversationId(conversationId: String): String = conversationId.ifBlank { UNASSIGNED }

    private fun modelSpanId(requestId: String): String = OtlpTracePayload.spanIdFrom("req:$requestId")

    private fun toolSpanId(
        requestId: String,
        toolUseId: String,
        ordinal: Int,
    ): String =
        if (toolUseId.isNotBlank()) {
            OtlpTracePayload.spanIdFrom("tool:$requestId:$toolUseId")
        } else {
            OtlpTracePayload.spanIdFrom("tool:$requestId:$ordinal")
        }

    private fun truncated(value: String): String =
        if (value.length <= MAX_ATTRIBUTE_CHARS) {
            value
        } else {
            value.take(MAX_ATTRIBUTE_CHARS) +
                "\n\n[... truncated: ${value.length - MAX_ATTRIBUTE_CHARS} more characters were not recorded]"
        }
}
