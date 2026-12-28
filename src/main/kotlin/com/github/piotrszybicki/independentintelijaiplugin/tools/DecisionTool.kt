package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfigurations
import com.github.piotrszybicki.independentintelijaiplugin.settings.DecisionModelConfig
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

class DecisionTool(
    private val project: Project,
    private val configProvider: () -> DecisionModelConfig = {
        AgentConfigurations.getInstance(project).decisionModel().decisionModel
    },
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val client: HttpClient = HttpClient.newBuilder().connectTimeout(timeout).build(),
) : AICodingAgentTool {
    override val name = TOOL_NAME

    override val description =
        "Calls the configured decision model (System One / Decision-1.1) to make structured " +
            "yes/no determinations, scoring, or multiple-choice classifications over a given state/context."

    override val inputSchema: JsonObject =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "state",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty("description", "The text, code, or context to evaluate.")
                        },
                    )
                    add(
                        "questions",
                        JsonObject().apply {
                            addProperty("type", "object")
                            addProperty(
                                "description",
                                "Map of question name to specification: " +
                                    "{ type: 'yes_no' | 'score' | 'choice', instructions: string, " +
                                    "criteria?: { <option>: <description> } }.",
                            )
                        },
                    )
                },
            )
            add(
                "required",
                JsonArray().apply {
                    add("state")
                    add("questions")
                },
            )
        }

    override fun execute(input: JsonObject): String {
        val state =
            input
                .get("state")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?.takeIf { it.isNotBlank() }
                ?: return "Error: 'state' must be a non-empty string."

        val questions =
            input
                .get("questions")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.takeIf { it.size() > 0 }
                ?: return "Error: 'questions' must be a non-empty JSON object."

        val config = configProvider()
        if (!config.isConfigured) {
            return "Error: Decision model is not configured. Configure \"${DecisionModelConfig.SECTION}\" " +
                "(url, token, optional model) in ${AgentConfiguration.FILE_NAME}."
        }

        val requestBody = buildRequestBody(state = state, questions = questions, model = config.model)
        return try {
            val request =
                HttpRequest
                    .newBuilder(URI.create(config.url.trim()))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("api-key", config.resolvedToken())
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                log.warn("Decision tool returned HTTP ${response.statusCode()}")
                return "Error: Decision model returned HTTP ${response.statusCode()}: ${response.body()}"
            }
            response.body()
        } catch (e: Exception) {
            log.warn("Decision tool request failed: ${e.message}")
            "Error: Decision model request failed: ${e.message}"
        }
    }

    companion object {
        const val TOOL_NAME = "decide"
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(15)
        private val log = Logger.getInstance(DecisionTool::class.java)

        internal fun buildRequestBody(
            state: String,
            questions: JsonObject,
            model: String,
        ): String =
            JsonObject()
                .apply {
                    addProperty("model", model)
                    addProperty("state", state)
                    add("questions", questions)
                }.toString()
    }
}
