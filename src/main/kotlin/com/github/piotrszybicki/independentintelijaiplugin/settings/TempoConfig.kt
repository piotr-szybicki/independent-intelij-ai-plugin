package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.google.gson.JsonObject
import java.net.URI

data class TempoConfig(
    val url: String,
    val enabled: Boolean,
    val serviceName: String = DEFAULT_SERVICE_NAME,
) {
    val isActive: Boolean get() = enabled && url.isNotBlank()

    val resolvedTracesUrl: String
        get() = normalizeTracesUrl(url)

    fun toJson(): JsonObject =
        JsonObject().apply {
            addProperty(URL, url)
            addProperty(ENABLED, enabled)
            addProperty(SERVICE_NAME, serviceName)
        }

    companion object {
        const val SECTION = "tempo"
        const val DEFAULT_URL = "http://localhost:4318/v1/traces"
        const val DEFAULT_SERVICE_NAME = "independent-ai-plugin"

        private const val URL = "url"
        private const val ENABLED = "enabled"
        private const val SERVICE_NAME = "service-name"
        private const val TRACES_PATH = "/v1/traces"

        val OFF = TempoConfig(url = "", enabled = false, serviceName = DEFAULT_SERVICE_NAME)

        fun normalizeTracesUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            val uri = runCatching { URI.create(trimmed) }.getOrNull() ?: return trimmed
            val path = uri.path.orEmpty()
            return if (path.isEmpty() || path == "/") "$trimmed$TRACES_PATH" else trimmed
        }

        fun validateUrl(raw: String): String? {
            val normalized = normalizeTracesUrl(raw)
            if (normalized.isEmpty()) return "No Tempo URL is configured."
            val uri =
                runCatching { URI.create(normalized) }.getOrNull()
                    ?: return "Invalid Tempo URL: $raw"
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                return "Tempo URL must use http:// or https://"
            }
            if (uri.host.isNullOrBlank()) {
                return "Tempo URL must include a host"
            }
            return null
        }

        fun parse(text: String): TempoConfig {
            val entry = JsonConfigSection.parseSection(text, SECTION) ?: return OFF
            val url = JsonConfigSection.stringField(entry, SECTION, URL, "\"$SECTION\".$URL must be a URL in quotes")
            val enabled = JsonConfigSection.booleanField(entry, SECTION, ENABLED)
            val serviceName =
                JsonConfigSection
                    .stringField(entry, SECTION, SERVICE_NAME)
                    .ifEmpty { DEFAULT_SERVICE_NAME }
            return TempoConfig(url = url, enabled = enabled, serviceName = serviceName)
        }
    }
}
