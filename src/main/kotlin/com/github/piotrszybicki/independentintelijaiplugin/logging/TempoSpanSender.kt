package com.github.piotrszybicki.independentintelijaiplugin.logging

import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.TempoConfig
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.ProjectManager
import com.intellij.util.concurrency.AppExecutorUtil
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

internal object TempoSpanSender {
    private val fallback = Logger.getInstance(TempoSpanSender::class.java)
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("AI plugin Tempo trace exporter", 1)
    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
            .build()

    @Volatile
    private var nextAttemptAt = 0L

    @Volatile
    private var dropped = 0

    @Volatile
    private var badUrlWarned = ""

    private const val CONNECT_TIMEOUT_SECONDS = 5L
    private const val REQUEST_TIMEOUT_SECONDS = 10L
    private const val RETRY_INTERVAL_MILLIS = 30_000L

    fun isEnabled(): Boolean = configuredTempo() != null

    fun submitSpan(span: OtlpSpan) {
        val config = configuredTempo() ?: return
        val endpoint = config.resolvedTracesUrl
        val serviceName = config.serviceName
        executor.execute {
            if (System.currentTimeMillis() < nextAttemptAt) {
                dropped++
                return@execute
            }
            runCatching {
                val payload = OtlpTracePayload.exportRequest(serviceName, listOf(span))
                val response = sendPayload(endpoint, payload)
                if (response.statusCode() !in 200..299) {
                    error("HTTP ${response.statusCode()}: ${response.body().take(200)}")
                }
            }.onSuccess {
                if (dropped > 0) {
                    fallback.info(
                        "Tempo tracing recovered; $dropped span(s) were dropped while $endpoint was unreachable",
                    )
                    dropped = 0
                }
                nextAttemptAt = 0L
            }.onFailure {
                if (nextAttemptAt == 0L) {
                    val retrySeconds = RETRY_INTERVAL_MILLIS / 1000
                    fallback.warn(
                        "Could not export trace span to Tempo at $endpoint; retrying in ${retrySeconds}s",
                        it,
                    )
                }
                nextAttemptAt = System.currentTimeMillis() + RETRY_INTERVAL_MILLIS
                dropped++
            }
        }
    }

    fun sendSync(spans: List<OtlpSpan>) {
        if (spans.isEmpty()) return
        val config = configuredTempo() ?: return
        runCatching {
            val payload = OtlpTracePayload.exportRequest(config.serviceName, spans)
            sendPayload(config.resolvedTracesUrl, payload)
        }
    }

    fun test(
        url: String,
        serviceName: String = TempoConfig.DEFAULT_SERVICE_NAME,
    ): String {
        val problem = TempoConfig.validateUrl(url)
        if (problem != null) return problem
        val endpoint = TempoConfig.normalizeTracesUrl(url)
        val payload = OtlpTracePayload.emptyExportRequest(serviceName)
        return try {
            val response = sendPayload(endpoint, payload)
            if (response.statusCode() in 200..299) {
                resetBackoff()
                "Connected to Tempo OTLP/HTTP endpoint.\n" +
                    "Endpoint: $endpoint\n" +
                    "HTTP ${response.statusCode()} OK."
            } else {
                "Tempo responded with HTTP ${response.statusCode()}: ${response.body().take(300)}"
            }
        } catch (e: Exception) {
            "Could not connect to Tempo at $endpoint: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun resetBackoff() {
        nextAttemptAt = 0L
        dropped = 0
    }

    private fun sendPayload(
        endpoint: String,
        payload: String,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun configuredTempo(): TempoConfig? =
        runCatching {
            val project = ProjectManager.getInstance().openProjects.firstOrNull() ?: return@runCatching null
            val loaded = AgentConfigurations.getInstance(project).tempo()
            loaded.error?.let {
                complain(it)
                return@runCatching null
            }
            val tempo = loaded.tempo
            if (!tempo.isActive) return@runCatching null
            TempoConfig.validateUrl(tempo.url)?.let {
                complain(it)
                return@runCatching null
            }
            tempo
        }.getOrNull()

    private fun complain(reason: String) {
        if (badUrlWarned != reason) {
            badUrlWarned = reason
            fallback.warn("Nothing is being exported to Tempo: $reason")
        }
    }
}
