package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.diagnostic.Logger
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

internal data class ShellHangContext(
    val command: String,
    val shellDialect: String,
    val idleSeconds: Long,
    val outputTail: String,
)

internal data class ShellHangClassification(
    val decision: ShellHangDecision,
    val confidence: Double? = null,
)

internal fun interface ShellHangClassifier {
    fun classify(context: ShellHangContext): ShellHangClassification?
}

internal class SystemOneHangClassifier(
    private val endpoint: String,
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val client: HttpClient = HttpClient.newBuilder().connectTimeout(timeout).build(),
) : ShellHangClassifier {
    override fun classify(context: ShellHangContext): ShellHangClassification? {
        if (endpoint.isBlank() || apiKey.isBlank()) return null
        return try {
            val request =
                HttpRequest
                    .newBuilder(URI.create(endpoint.trim()))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("api-key", apiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(buildRequestBody(context, model)))
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                log.warn("Decision classifier returned HTTP ${response.statusCode()}")
                return null
            }
            parseResponse(response.body())
        } catch (e: Exception) {
            log.warn("Decision classifier request failed: ${e.message}")
            null
        }
    }

    companion object {
        const val DEFAULT_MODEL = "Decision-1.1"
        const val ENV_ENDPOINT = "SYSTEM_ONE_ENDPOINT"
        const val ENV_API_KEY = "SYSTEM_ONE_API_KEY"
        const val ENV_MODEL = "SYSTEM_ONE_MODEL"
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(10)
        private val log = Logger.getInstance(SystemOneHangClassifier::class.java)

        fun fromEnvironment(env: (String) -> String? = System::getenv): SystemOneHangClassifier? {
            val endpoint = env(ENV_ENDPOINT)?.trim().orEmpty()
            val apiKey = env(ENV_API_KEY)?.trim().orEmpty()
            if (endpoint.isEmpty() || apiKey.isEmpty()) return null
            val model = env(ENV_MODEL)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
            return SystemOneHangClassifier(endpoint = endpoint, apiKey = apiKey, model = model)
        }

        internal fun buildRequestBody(
            context: ShellHangContext,
            model: String = DEFAULT_MODEL,
        ): String {
            val state =
                buildString {
                    appendLine("Shell: ${context.shellDialect}")
                    appendLine("Command: ${context.command}")
                    appendLine("Idle for: ${context.idleSeconds} seconds (no CPU activity, no new output)")
                    appendLine("Recent output:")
                    append(context.outputTail.ifBlank { "(no output)" })
                }

            val criteria =
                JsonObject().apply {
                    addProperty(
                        "wait",
                        "The command is legitimately busy or waiting on slow I/O, network, build, or sleep.",
                    )
                    addProperty(
                        "send_input",
                        "The command is waiting for interactive user input at a prompt.",
                    )
                    addProperty(
                        "kill",
                        "The command is stuck on an unintended editor, pager, or infinite hang and should be stopped.",
                    )
                    addProperty(
                        "ask_user",
                        "Ambiguous situation, password/credential prompt, or destructive confirmation needing the user.",
                    )
                }

            val actionQuestion =
                JsonObject().apply {
                    addProperty("type", "choice")
                    addProperty(
                        "instructions",
                        "Which action should be taken for this idle shell command?",
                    )
                    add("criteria", criteria)
                }

            val questions =
                JsonObject().apply {
                    add("action", actionQuestion)
                }

            return JsonObject()
                .apply {
                    addProperty("model", model)
                    addProperty("state", state)
                    add("questions", questions)
                }.toString()
        }

        internal fun parseResponse(body: String): ShellHangClassification? {
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
            val actionObj =
                root.getAsJsonObject("answers")?.getAsJsonObject("action")
                    ?: root.getAsJsonObject("results")?.getAsJsonObject("action")
                    ?: root.getAsJsonObject("action")
            val rawChoice =
                actionObj?.get("choice")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: actionObj?.get("value")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: actionObj?.get("answer")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: root.get("action")?.takeIf { it.isJsonPrimitive }?.asString
            val decision = ShellHangDecision.fromApiValue(rawChoice) ?: return null
            val confidence =
                actionObj?.get("confidence")?.takeIf { it.isJsonPrimitive }?.asDouble
                    ?: actionObj?.get("probability")?.takeIf { it.isJsonPrimitive }?.asDouble
                    ?: actionObj
                        ?.getAsJsonObject("probabilities")
                        ?.get(rawChoice)
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asDouble
            return ShellHangClassification(decision = decision, confidence = confidence)
        }
    }
}
