package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration
import com.github.piotrszybicki.independentintelijaiplugin.settings.AuthScheme
import com.github.piotrszybicki.independentintelijaiplugin.settings.WireProtocol
import java.net.URI

data class AICodingAgentEndpoint(
    val url: String,
    val token: String,
    val authScheme: AuthScheme,
    val protocol: WireProtocol,
    val extraHeaders: Map<String, String>,
    val requestTimeoutSeconds: Int = AgentConfiguration.DEFAULT_REQUEST_TIMEOUT_SECONDS,
    val configurationName: String = "",
    val tokenEnvVar: String? = null,
) {
    fun headers(): Map<String, String> =
        buildMap {
            put("content-type", "application/json")
            putAll(extraHeaders)
            put(authScheme.headerName, authScheme.headerValue(token))
        }

    fun validate(): String? {
        if (token.isBlank()) {
            val configuration = configurationName.takeIf { it.isNotBlank() }?.let { " \"$it\"" }.orEmpty()
            return if (tokenEnvVar != null) {
                "the token for configuration$configuration is read from \$$tokenEnvVar, which is " +
                    "empty or undefined in the IDE's environment -- set it and restart the IDE, " +
                    "which only sees the variables it was launched with"
            } else {
                "configuration$configuration has no \"token\" -- put the token in " +
                    "${AgentConfiguration.FILE_NAME}, or write \$NAME there to read it from an " +
                    "environment variable"
            }
        }
        if (url.isBlank()) return "no endpoint URL is configured"
        val uri =
            runCatching { URI(url) }.getOrNull()
                ?: return "the endpoint URL is not a valid URL: $url"
        if (uri.scheme?.lowercase() !in setOf("http", "https")) {
            return "the endpoint URL must start with http:// or https:// -- got: $url"
        }
        if (uri.host.isNullOrBlank()) return "the endpoint URL has no host: $url"

        val path =
            uri.path
                .orEmpty()
                .trimEnd('/')
                .lowercase()
        UNSUPPORTED_PATH_SUFFIXES.firstOrNull { path.endsWith(it) }?.let {
            return "the endpoint URL ends in $it, but only the OpenAI Responses API (…/responses) is supported" +
                " -- change the \"url\" of this entry in ${AgentConfiguration.FILE_NAME}"
        }

        val implied = WireProtocol.impliedBy(uri.path.orEmpty())
        if (implied != null && implied != protocol) {
            return "the endpoint URL looks like a ${implied.displayName.substringBefore(" (")} " +
                "endpoint, but the API protocol is set to ${protocol.displayName.substringBefore(" (")}" +
                " -- change the \"url\" or the \"protocol\" of this entry in ${AgentConfiguration.FILE_NAME}"
        }
        return null
    }

    companion object {
        private val UNSUPPORTED_PATH_SUFFIXES = listOf("/chat/completions", "/messages")

        fun from(configuration: AgentConfiguration): AICodingAgentEndpoint =
            AICodingAgentEndpoint(
                url = configuration.url,
                token = configuration.resolvedToken,
                authScheme = configuration.authScheme,
                protocol = configuration.protocol,
                extraHeaders = configuration.extraHeaders,
                requestTimeoutSeconds = configuration.requestTimeoutSeconds,
                configurationName = configuration.name,
                tokenEnvVar = configuration.tokenEnvVar,
            )
    }
}
