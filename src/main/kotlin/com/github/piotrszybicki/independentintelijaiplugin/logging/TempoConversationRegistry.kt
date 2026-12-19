package com.github.piotrszybicki.independentintelijaiplugin.logging

import java.math.BigDecimal
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object TempoConversationRegistry {
    private const val MAX_PARENT_DEPTH = 16

    private val activeConversations = ConcurrentHashMap<String, ActiveConversation>()
    private val parentLinks = ConcurrentHashMap<String, String>()
    private val agentNames = ConcurrentHashMap<String, String>()
    private val runNumbers = ConcurrentHashMap<String, AtomicInteger>()
    private val announcedRoots = ConcurrentHashMap.newKeySet<String>()

    init {
        Runtime.getRuntime().addShutdownHook(
            Thread({ TempoSpanSender.sendSync(drainAll()) }, "AI plugin Tempo shutdown flush"),
        )
    }

    private data class ActiveConversation(
        val conversationId: String,
        val spanId: String,
        val parentChatId: String?,
        val agentName: String?,
        val startedAtMillis: Long,
        @Volatile var lastActivityAtMillis: Long = startedAtMillis,
        @Volatile var hasError: Boolean = false,
        @Volatile var totalCostUsd: BigDecimal = BigDecimal.ZERO,
        val requestCount: AtomicInteger = AtomicInteger(),
        val toolCallCount: AtomicInteger = AtomicInteger(),
        val subAgentCount: AtomicInteger = AtomicInteger(),
        val totalInputTokens: AtomicInteger = AtomicInteger(),
        val totalOutputTokens: AtomicInteger = AtomicInteger(),
    ) {
        val isSubAgent: Boolean get() = !parentChatId.isNullOrBlank() || !agentName.isNullOrBlank()

        fun touch(timestampMillis: Long = System.currentTimeMillis()) {
            if (timestampMillis > lastActivityAtMillis) {
                lastActivityAtMillis = timestampMillis
            }
        }

        fun toSpan(): OtlpSpan {
            val rootId = rootConversationId(conversationId)
            val parentSpanId = parentChatId?.takeIf { it.isNotBlank() }?.let(::spanId).orEmpty()
            val spanName =
                when {
                    !agentName.isNullOrBlank() -> "agent.$agentName"
                    isSubAgent -> "agent.sub"
                    else -> "conversation"
                }
            return OtlpSpan(
                traceId = OtlpTracePayload.traceIdFrom(rootId),
                spanId = spanId,
                parentSpanId = parentSpanId,
                name = spanName,
                kind = OtlpTracePayload.SPAN_KIND_INTERNAL,
                startTimeUnixNano = OtlpTracePayload.millisToNanos(startedAtMillis),
                endTimeUnixNano = OtlpTracePayload.millisToNanos(maxOf(lastActivityAtMillis, startedAtMillis)),
                attributes = buildAttributes(rootId),
                statusCode = if (hasError) OtlpTracePayload.STATUS_CODE_ERROR else OtlpTracePayload.STATUS_CODE_OK,
                serviceName = serviceNameFor(conversationId),
            )
        }

        private fun buildAttributes(rootId: String): Map<String, Any?> {
            val attrs = linkedMapOf<String, Any?>()
            attrs["conversation.id"] = conversationId
            attrs["conversation.root_id"] = rootId
            parentChatId?.takeIf { it.isNotBlank() }?.let { attrs["conversation.parent_id"] = it }
            agentName?.takeIf { it.isNotBlank() }?.let { attrs["agent.name"] = it }
            attrs["conversation.is_sub_agent"] = isSubAgent
            attrs["conversation.request_count"] = requestCount.get()
            attrs["conversation.tool_call_count"] = toolCallCount.get()
            attrs["conversation.sub_agent_count"] = subAgentCount.get()
            attrs["gen_ai.usage.total_input_tokens"] = totalInputTokens.get()
            attrs["gen_ai.usage.output_tokens"] = totalOutputTokens.get()
            if (totalCostUsd.signum() > 0) attrs["gen_ai.usage.cost_usd"] = totalCostUsd.toPlainString()
            return attrs
        }
    }

    fun register(
        conversationId: String,
        parentChatId: String? = null,
        agentName: String? = null,
        startedAtMillis: Long = System.currentTimeMillis(),
    ) {
        val id = conversationId.trim()
        if (id.isEmpty()) return
        val parent = parentChatId?.trim()?.takeIf { it.isNotEmpty() && it != id }
        val normalizedAgent = agentName?.trim()?.takeIf { it.isNotEmpty() }
        if (parent != null) {
            parentLinks[id] = parent
            ensure(parent).subAgentCount.incrementAndGet()
        }
        if (normalizedAgent != null) {
            agentNames[id] = normalizedAgent
        }
        activeConversations.compute(id) { _, existing ->
            if (existing == null) {
                ActiveConversation(
                    conversationId = id,
                    spanId = nextSpanId(id),
                    parentChatId = parent,
                    agentName = normalizedAgent ?: agentNames[id],
                    startedAtMillis = startedAtMillis,
                )
            } else {
                existing.touch(startedAtMillis)
                existing.copy(
                    parentChatId = existing.parentChatId ?: parent,
                    agentName = existing.agentName ?: normalizedAgent,
                )
            }
        }
    }

    fun onSwitching(
        previousId: String?,
        nextId: String?,
    ) {
        val prev = previousId?.trim().orEmpty()
        val next = nextId?.trim().orEmpty()
        if (prev.isEmpty() || prev == next) return
        if (isSubAgent(prev)) {
            end(prev)
        }
        if (next.isNotEmpty() && rootConversationId(prev) == rootConversationId(next)) return
        val rootId = rootConversationId(prev)
        activeConversations.keys
            .filter { rootConversationId(it) == rootId }
            .forEach(::end)
    }

    fun endIfSubAgent(conversationId: String) {
        val id = conversationId.trim()
        if (id.isEmpty() || !isSubAgent(id)) return
        end(id)
    }

    fun end(conversationId: String) {
        val id = conversationId.trim()
        if (id.isEmpty()) return
        val removed = activeConversations.remove(id) ?: return
        announcedRoots.remove(id)
        touchAncestors(removed.parentChatId, removed.lastActivityAtMillis)
        TempoSpanSender.submitSpan(removed.toSpan())
    }

    fun recordRequest(
        conversationId: String,
        timestampMillis: Long,
    ) {
        val conv = ensure(conversationId, timestampMillis)
        conv.requestCount.incrementAndGet()
        conv.touch(timestampMillis)
        touchAncestors(conv.parentChatId, timestampMillis)
        announceRootIfNeeded(conv)
    }

    fun recordToolCall(
        conversationId: String,
        startedAtMillis: Long,
        finishedAtMillis: Long,
        isError: Boolean,
    ) {
        val conv = ensure(conversationId, startedAtMillis)
        conv.toolCallCount.incrementAndGet()
        conv.touch(finishedAtMillis)
        if (isError) conv.hasError = true
        touchAncestors(conv.parentChatId, finishedAtMillis)
    }

    fun touch(
        conversationId: String,
        timestampMillis: Long,
        isError: Boolean = false,
    ) {
        val conv = ensure(conversationId, timestampMillis)
        conv.touch(timestampMillis)
        if (isError) conv.hasError = true
        touchAncestors(conv.parentChatId, timestampMillis)
    }

    fun recordUsage(
        conversationId: String,
        inputTokens: Int,
        outputTokens: Int,
        cost: BigDecimal?,
    ) {
        var current: String? = conversationId
        var steps = 0
        while (!current.isNullOrBlank() && steps < MAX_PARENT_DEPTH) {
            activeConversations[current]?.let { conv ->
                conv.totalInputTokens.addAndGet(inputTokens)
                conv.totalOutputTokens.addAndGet(outputTokens)
                if (cost != null) {
                    synchronized(conv) { conv.totalCostUsd = conv.totalCostUsd.add(cost) }
                }
            }
            current = parentLinks[current]
            steps++
        }
    }

    fun rootConversationId(conversationId: String): String {
        var current = conversationId
        val visited = mutableSetOf<String>()
        while (visited.add(current) && visited.size <= MAX_PARENT_DEPTH) {
            val parent = parentLinks[current] ?: return current
            current = parent
        }
        return current
    }

    fun serviceNameFor(conversationId: String): String? {
        val agent = agentNames[conversationId]
        return when {
            !agent.isNullOrBlank() -> "agent:$agent"
            parentLinks.containsKey(conversationId) -> "sub-agent"
            else -> null
        }
    }

    fun spanId(conversationId: String): String =
        activeConversations[conversationId]?.spanId ?: OtlpTracePayload.spanIdFrom("conv:$conversationId")

    private fun isSubAgent(conversationId: String): Boolean =
        parentLinks.containsKey(conversationId) || agentNames.containsKey(conversationId)

    private fun nextSpanId(conversationId: String): String {
        val run = runNumbers.computeIfAbsent(conversationId) { AtomicInteger() }.getAndIncrement()
        return if (run == 0) {
            OtlpTracePayload.spanIdFrom("conv:$conversationId")
        } else {
            OtlpTracePayload.spanIdFrom("conv:$conversationId:$run")
        }
    }

    private fun ensure(
        conversationId: String,
        startedAtMillis: Long = System.currentTimeMillis(),
    ): ActiveConversation =
        activeConversations.computeIfAbsent(conversationId) { id ->
            ActiveConversation(
                conversationId = id,
                spanId = nextSpanId(id),
                parentChatId = parentLinks[id],
                agentName = agentNames[id],
                startedAtMillis = startedAtMillis,
            )
        }

    private fun touchAncestors(
        parentChatId: String?,
        timestampMillis: Long,
    ) {
        var current = parentChatId
        var steps = 0
        while (!current.isNullOrBlank() && steps < MAX_PARENT_DEPTH) {
            activeConversations[current]?.touch(timestampMillis)
            current = parentLinks[current]
            steps++
        }
    }

    private fun announceRootIfNeeded(conv: ActiveConversation) {
        if (conv.isSubAgent) return
        if (!announcedRoots.add(conv.conversationId)) return
        TempoSpanSender.submitSpan(conv.toSpan())
    }

    private fun drainAll(): List<OtlpSpan> =
        activeConversations.values.map { active ->
            activeConversations.remove(active.conversationId)
            announcedRoots.remove(active.conversationId)
            active.toSpan()
        }
}
