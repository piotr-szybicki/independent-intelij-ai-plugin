package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class AgentConfiguration(
    val name: String,
    val model: String,
    val models: List<String>,
    val url: String,
    val token: String,
    val authScheme: AuthScheme,
    val protocol: WireProtocol,
    val thinking: ThinkingMode,
    val effort: Effort,
    val contextWindowTokens: Int,
    val requestTimeoutSeconds: Int,
    val extraHeaders: Map<String, String>,
) {
    val tokenEnvVar: String? get() = EnvironmentToken.variableName(token)

    fun withModel(wanted: String): AgentConfiguration =
        if (wanted.isNotBlank() && wanted in models) copy(model = wanted) else this

    val resolvedToken: String
        get() = tokenEnvVar?.let { System.getenv(it)?.trim().orEmpty() } ?: token.trim()

    val tokenDescription: String
        get() =
            tokenEnvVar?.let { variable ->
                if (resolvedToken.isBlank()) {
                    "\$$variable -- empty or undefined in the IDE's environment"
                } else {
                    "\$$variable -- set"
                }
            } ?: if (token.isBlank()) "not set in the configuration file" else "written in the configuration file"

    fun toJson(): JsonObject =
        JsonObject().apply {
            addProperty(NAME, name)
            addProperty(MODEL, model)
            add(MODELS, JsonArray().apply { models.forEach { add(it) } })
            addProperty(URL, url)
            addProperty(TOKEN, token)
            addProperty(HEADER_TYPE, authScheme.headerName)
            addProperty(PROTOCOL, protocol.wireName)
            addProperty(THINKING, thinking.fileName)
            addProperty(EFFORT, effort.fileName)
            addProperty(CONTEXT_WINDOW, contextWindowTokens)
            addProperty(REQUEST_TIMEOUT, requestTimeoutSeconds)
            add(
                CUSTOMIZATIONS,
                JsonObject().apply {
                    add(
                        EXTRA_HEADERS,
                        JsonObject().apply { extraHeaders.forEach { (key, value) -> addProperty(key, value) } },
                    )
                },
            )
        }

    companion object {
        const val FILE_NAME = "independent-ai-plugin-settings.json"
        const val PATH_ENV_VAR = "INTELIJ_AI_SETTINGS"
        const val SETUP_INSTRUCTIONS =
            "Set INTELIJ_AI_SETTINGS to the absolute path of an independent-ai-plugin-settings.json file, " +
                "then restart the IDE."

        const val DEFAULT_MODEL = "gpt-5"
        const val DEFAULT_ENDPOINT_URL = "https://api.openai.com/v1/responses"
        const val DEFAULT_CONTEXT_WINDOW = 200_000
        const val DEFAULT_REQUEST_TIMEOUT_SECONDS = 60

        internal const val CONFIGURATIONS = "providers"
        internal const val NAME = "name"
        internal const val MODEL = "default-model"
        internal const val MODELS = "models"
        internal const val URL = "url"
        internal const val TOKEN = "token"
        internal const val HEADER_TYPE = "header-type"
        internal const val PROTOCOL = "protocol"
        internal const val THINKING = "thinking"
        internal const val EFFORT = "effort"
        internal const val CONTEXT_WINDOW = "context-window"
        internal const val REQUEST_TIMEOUT = "request-timeout-seconds"
        internal const val CUSTOMIZATIONS = "additional-customizations"
        internal const val EXTRA_HEADERS = "extra-headers"

        fun environmentProblem(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            return when {
                trimmed.isEmpty() -> "$PATH_ENV_VAR is not set."
                configuredPath(trimmed) == null -> "$PATH_ENV_VAR does not name a usable path: $trimmed."
                else -> null
            }
        }

        fun configuredPath(raw: String?): Path? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val home = System.getProperty("user.home").orEmpty()
            val expanded =
                when {
                    trimmed == "~" -> home
                    trimmed.startsWith("~/") || trimmed.startsWith("~\\") -> home + trimmed.substring(1)
                    else -> trimmed
                }
            val candidate = runCatching { Paths.get(expanded) }.getOrNull() ?: return null
            if (!candidate.isAbsolute) return null
            val path = candidate.normalize()
            return path.takeUnless { Files.isDirectory(it) }
        }

        val DEFAULT =
            AgentConfiguration(
                name = "OpenAI GPT",
                model = DEFAULT_MODEL,
                models = listOf(DEFAULT_MODEL, "gpt-5-mini"),
                url = DEFAULT_ENDPOINT_URL,
                token = "$" + AICodingAgentCredentials.ENV_VAR,
                authScheme = AuthScheme.BEARER,
                protocol = WireProtocol.OPENAI_RESPONSES,
                thinking = ThinkingMode.ADAPTIVE,
                effort = Effort.MEDIUM,
                contextWindowTokens = DEFAULT_CONTEXT_WINDOW,
                requestTimeoutSeconds = DEFAULT_REQUEST_TIMEOUT_SECONDS,
                extraHeaders = emptyMap(),
            )

        val STARTER = listOf(DEFAULT)

        fun parseAll(text: String): List<AgentConfiguration> = AgentConfigurationParser.parseAll(text)

        fun render(
            configurations: List<AgentConfiguration>,
            database: UsageDatabaseConfig = UsageDatabaseConfig.OFF,
        ): String {
            val root =
                JsonObject().apply {
                    add(UsageDatabaseConfig.SECTION, database.toJson())
                    add(CONFIGURATIONS, JsonArray().apply { configurations.forEach { add(it.toJson()) } })
                }
            return GsonBuilder()
                .setPrettyPrinting()
                .disableHtmlEscaping()
                .create()
                .toJson(root) + "\n"
        }
    }
}
