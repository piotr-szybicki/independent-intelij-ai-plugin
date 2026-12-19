package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelExchangeLog
import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelTrafficLog
import com.github.piotrszybicki.independentintelijaiplugin.logging.ModelUsageDatabase
import com.github.piotrszybicki.independentintelijaiplugin.logging.TempoTraceExporter
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

object AICodingAgentClient {
    private val LOG = ModelTrafficLog

    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .build()

    fun sendMessage(
        endpoint: AICodingAgentEndpoint,
        model: String,
        maxTokens: Int? = null,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition> = emptyList(),
        system: String? = null,
        reasoning: ReasoningOptions = ReasoningOptions.PROVIDER_DEFAULT,
        conversationId: String = "",
    ): AICodingAgentTurn =
        sendMessageAttempt(endpoint, model, maxTokens, messages, tools, system, reasoning, conversationId, 0)

    internal fun withOrphanedToolUsesAnswered(messages: List<ChatMessage>): List<ChatMessage> =
        AnthropicHistoryPrep.withOrphanedToolUsesAnswered(messages)

    @Suppress("LongParameterList")
    private fun sendMessageAttempt(
        endpoint: AICodingAgentEndpoint,
        model: String,
        maxTokens: Int?,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        system: String?,
        reasoning: ReasoningOptions,
        conversationId: String,
        retryCount: Int,
    ): AICodingAgentTurn {
        endpoint.validate()?.let { throw AICodingAgentApiException("Cannot send the request: $it") }

        val repaired = withOrphanedToolUsesAnswered(messages)
        val requestBody =
            OpenAiProtocol
                .responsesRequest(model, maxTokens, system, repaired, tools, cacheKey = conversationId)
                .toString()
        val requestId = logRequest(endpoint, model, conversationId, requestBody)

        val startedAt = System.currentTimeMillis()
        val response = executeHttp(endpoint, requestBody, conversationId, requestId, startedAt)
        val elapsed = System.currentTimeMillis() - startedAt
        val root = parseJsonObject(response.body())

        logResponse(conversationId, requestId, root, response, elapsed)

        if (response.statusCode() !in 200..299) {
            val error = errorMessage(root) ?: "HTTP ${response.statusCode()}: ${response.body()}"
            ModelUsageDatabase.recordFailure(conversationId, requestId, elapsed, error)
            TempoTraceExporter.recordFailure(conversationId, requestId, elapsed, error)
            val retryDelay =
                if (response.statusCode() == 429) {
                    rateLimitRetryDelay(response.headers().firstValue("Retry-After").orElse(null), retryCount)
                } else {
                    null
                }
            if (retryDelay != null) {
                LOG.info("Rate limited; retrying in ${retryDelay}ms (retry ${retryCount + 1})")
                Thread.sleep(retryDelay)
                return sendMessageAttempt(
                    endpoint,
                    model,
                    maxTokens,
                    messages,
                    tools,
                    system,
                    reasoning,
                    conversationId,
                    retryCount + 1,
                )
            }
            throw AICodingAgentApiException(error)
        }
        if (root == null) throw AICodingAgentApiException("Empty or unrecognised response from ${endpoint.url}")

        val turn = OpenAiProtocol.parseResponses(root)
        logUsage(conversationId, requestId, model, turn.usage)
        return turn.copy(requestId = requestId)
    }

    private fun executeHttp(
        endpoint: AICodingAgentEndpoint,
        requestBody: String,
        conversationId: String,
        requestId: String,
        startedAt: Long,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder()
                .uri(URI.create(endpoint.url))
                .timeout(Duration.ofSeconds(endpoint.requestTimeoutSeconds.toLong()))
                .apply { endpoint.headers().forEach { (name, value) -> header(name, value) } }
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build()
        return try {
            httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (e: InterruptedException) {
            recordTransportFailure(conversationId, requestId, startedAt, "API request interrupted", e)
            Thread.currentThread().interrupt()
            throw e
        } catch (e: Exception) {
            recordTransportFailure(conversationId, requestId, startedAt, "API request failed", e)
            throw AICodingAgentApiException("Could not reach ${endpoint.url}: ${e.message}")
        }
    }

    private fun recordTransportFailure(
        conversationId: String,
        requestId: String,
        startedAt: Long,
        label: String,
        error: Throwable,
    ) {
        LOG.info("$label: ${error.message}")
        val elapsed = System.currentTimeMillis() - startedAt
        ModelExchangeLog.recordFailure(conversationId, requestId, error.toString())
        ModelUsageDatabase.recordFailure(conversationId, requestId, elapsed, error.toString())
        TempoTraceExporter.recordFailure(conversationId, requestId, elapsed, error.toString())
    }

    private fun logRequest(
        endpoint: AICodingAgentEndpoint,
        model: String,
        conversationId: String,
        requestBody: String,
    ): String {
        LOG.info("${endpoint.protocol.name} request -> ${endpoint.url}: $requestBody")
        val requestId = ModelExchangeLog.newRequestId()
        ModelExchangeLog.recordRequest(conversationId, requestId, requestBody)
        ModelUsageDatabase.recordRequest(
            conversationId,
            requestId,
            endpoint.protocol.name,
            endpoint.url,
            model,
            requestBody,
        )
        TempoTraceExporter.recordRequest(
            conversationId,
            requestId,
            endpoint.protocol.name,
            endpoint.url,
            model,
            requestBody,
        )
        return requestId
    }

    private fun logResponse(
        conversationId: String,
        requestId: String,
        root: JsonObject?,
        response: HttpResponse<String>,
        elapsed: Long,
    ) {
        LOG.info("response <- ${response.statusCode()}: ${response.body()}")
        ModelExchangeLog.recordResponse(conversationId, requestId, response.body())
        ModelUsageDatabase.recordResponse(
            conversationId,
            requestId,
            providerResponseId(root),
            response.statusCode(),
            elapsed,
            response.body(),
            response.headers().map(),
        )
        TempoTraceExporter.recordResponse(
            conversationId,
            requestId,
            providerResponseId(root),
            response.statusCode(),
            elapsed,
            response.body(),
            response.headers().map(),
        )
    }

    private fun logUsage(
        conversationId: String,
        requestId: String,
        model: String,
        usage: AICodingAgentUsage?,
    ) {
        if (usage != null) {
            LOG.info(
                "usage: input=${usage.input_tokens} output=${usage.output_tokens} " +
                    "cache_write=${usage.cache_creation_input_tokens} cache_read=${usage.cache_read_input_tokens}",
            )
            ModelUsageDatabase.recordUsage(
                conversationId,
                requestId,
                model,
                usage.input_tokens,
                usage.cache_creation_input_tokens,
                usage.cache_read_input_tokens,
                usage.output_tokens,
            )
            TempoTraceExporter.recordUsage(
                requestId,
                model,
                usage.input_tokens,
                usage.cache_creation_input_tokens,
                usage.cache_read_input_tokens,
                usage.output_tokens,
            )
        } else {
            TempoTraceExporter.finishRequest(requestId)
        }
    }

    private fun parseJsonObject(body: String): JsonObject? =
        runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject

    private fun providerResponseId(root: JsonObject?): String =
        root
            ?.get("id")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            .orEmpty()

    private fun errorMessage(root: JsonObject?): String? {
        val error = root?.get("error") ?: return null
        if (error.isJsonPrimitive) return error.asString.takeIf { it.isNotBlank() }
        if (!error.isJsonObject) return null
        return error.asJsonObject
            .get("message")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.takeIf { it.isNotBlank() }
    }
}
