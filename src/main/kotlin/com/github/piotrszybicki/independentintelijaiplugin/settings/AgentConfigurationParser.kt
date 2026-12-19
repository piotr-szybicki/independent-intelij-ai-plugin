package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.CONFIGURATIONS
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.CONTEXT_WINDOW
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.CUSTOMIZATIONS
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.EFFORT
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.EXTRA_HEADERS
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.HEADER_TYPE
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.MODEL
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.MODELS
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.NAME
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.PROTOCOL
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.REQUEST_TIMEOUT
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.THINKING
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.TOKEN
import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration.Companion.URL
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal object AgentConfigurationParser {
    fun parseAll(text: String): List<AgentConfiguration> {
        if (text.isBlank()) return emptyList()

        val root =
            try {
                JsonParser.parseString(text)
            } catch (e: Exception) {
                throw AgentConfigurationException("not valid JSON: ${e.message}")
            }

        val array: JsonArray =
            when {
                root == null || root.isJsonNull -> throw AgentConfigurationException("empty")
                root.isJsonArray -> root.asJsonArray
                root.isJsonObject ->
                    root.asJsonObject.get(CONFIGURATIONS)?.let {
                        if (it.isJsonArray) {
                            it.asJsonArray
                        } else {
                            throw AgentConfigurationException("\"$CONFIGURATIONS\" must be an array")
                        }
                    } ?: throw AgentConfigurationException("expected a \"$CONFIGURATIONS\" array at the top level")
                else -> throw AgentConfigurationException("expected a JSON object at the top level")
            }

        val seen = mutableSetOf<String>()
        return array.mapIndexed { index, element ->
            if (!element.isJsonObject) {
                throw AgentConfigurationException("configuration ${index + 1} must be an object")
            }
            parseOne(index, element.asJsonObject).also {
                if (!seen.add(it.name)) {
                    throw AgentConfigurationException("two configurations are both called \"${it.name}\"")
                }
            }
        }
    }

    private fun parseOne(
        index: Int,
        entry: JsonObject,
    ): AgentConfiguration {
        val where = "configuration ${index + 1}"
        if (entry.has("model")) {
            throw AgentConfigurationException("$where uses obsolete \"model\"; use \"default-model\"")
        }
        val name = entry.string(NAME).orEmpty().trim()
        if (name.isBlank()) throw AgentConfigurationException("$where has no \"$NAME\"")

        val url = entry.string(URL).orEmpty().trim()
        if (url.isBlank()) throw AgentConfigurationException("\"$name\" has no \"$URL\"")

        val listed = entry.strings(name, MODELS)
        val model =
            entry
                .string(MODEL)
                ?.trim()
                .orEmpty()
                .ifBlank { listed.firstOrNull().orEmpty() }
        if (model.isBlank()) {
            throw AgentConfigurationException("\"$name\" has no \"$MODEL\" and no \"$MODELS\"")
        }
        val models = if (model in listed) listed else listOf(model) + listed
        val detected = ProviderProfile.detect(url)
        val protocol = parseProtocol(name, entry.string(PROTOCOL)?.trim(), detected)
        val authScheme = parseAuthScheme(name, entry.string(HEADER_TYPE)?.trim(), detected)
        val thinking = parseThinking(name, entry.string(THINKING)?.trim(), protocol)
        val effort = parseEffort(name, entry.string(EFFORT)?.trim())
        val customizations = entry.get(CUSTOMIZATIONS)?.takeIf { it.isJsonObject }?.asJsonObject

        return AgentConfiguration(
            name = name,
            model = model,
            models = models,
            url = url,
            token = entry.string(TOKEN).orEmpty().trim(),
            authScheme = authScheme,
            protocol = protocol,
            thinking = thinking,
            effort = effort,
            contextWindowTokens =
                entry.int(name, CONTEXT_WINDOW, AgentConfiguration.DEFAULT_CONTEXT_WINDOW, minimum = 0),
            requestTimeoutSeconds =
                entry.int(name, REQUEST_TIMEOUT, AgentConfiguration.DEFAULT_REQUEST_TIMEOUT_SECONDS, minimum = 1),
            extraHeaders = customizations?.stringMap(name, EXTRA_HEADERS).orEmpty(),
        )
    }

    private fun parseProtocol(
        name: String,
        protocolName: String?,
        detected: ProviderProfile?,
    ): WireProtocol =
        if (protocolName.isNullOrBlank()) {
            detected?.protocol ?: WireProtocol.OPENAI_RESPONSES
        } else {
            WireProtocol.parse(protocolName)
                ?: throw AgentConfigurationException(
                    "\"$name\" has an unknown \"$PROTOCOL\" of \"$protocolName\" -- expected one of " +
                        WireProtocol.entries.joinToString(", ") { it.wireName },
                )
        }

    private fun parseAuthScheme(
        name: String,
        headerType: String?,
        detected: ProviderProfile?,
    ): AuthScheme =
        if (headerType.isNullOrBlank()) {
            detected?.authScheme ?: AuthScheme.BEARER
        } else {
            AuthScheme.parse(headerType)
                ?: throw AgentConfigurationException(
                    "\"$name\" has an unknown \"$HEADER_TYPE\" of \"$headerType\" -- expected one of " +
                        AuthScheme.entries.joinToString(", ") { it.headerName },
                )
        }

    private fun parseThinking(
        name: String,
        thinkingName: String?,
        protocol: WireProtocol,
    ): ThinkingMode =
        if (thinkingName.isNullOrBlank()) {
            ProviderProfile.defaultThinking(protocol)
        } else {
            ThinkingMode.parse(thinkingName)
                ?: throw AgentConfigurationException(
                    "\"$name\" has an unknown \"$THINKING\" of \"$thinkingName\" -- expected " +
                        ThinkingMode.entries.joinToString(", ") { it.fileName },
                )
        }

    private fun parseEffort(
        name: String,
        effortName: String?,
    ): Effort =
        if (effortName.isNullOrBlank()) {
            Effort.MEDIUM
        } else {
            Effort.parse(effortName)
                ?: throw AgentConfigurationException(
                    "\"$name\" has an unknown \"$EFFORT\" of \"$effortName\" -- expected one of " +
                        Effort.entries.joinToString(", ") { it.fileName },
                )
        }

    private fun JsonObject.string(field: String): String? = get(field)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.int(
        configuration: String,
        field: String,
        fallback: Int,
        minimum: Int,
    ): Int {
        val element = get(field) ?: return fallback
        val value =
            element
                .takeIf { it.isJsonPrimitive }
                ?.asString
                ?.trim()
                ?.toIntOrNull()
                ?: throw AgentConfigurationException("\"$configuration\".$field must be a whole number")
        if (value < minimum) {
            throw AgentConfigurationException("\"$configuration\".$field must be at least $minimum")
        }
        return value
    }

    private fun JsonObject.strings(
        configuration: String,
        field: String,
    ): List<String> {
        val element = get(field) ?: return emptyList()
        if (!element.isJsonArray) {
            throw AgentConfigurationException("\"$configuration\".$field must be an array of names")
        }
        return element.asJsonArray
            .filter { it.isJsonPrimitive }
            .map { it.asString.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun JsonObject.stringMap(
        configuration: String,
        field: String,
    ): Map<String, String> {
        val element = get(field) ?: return emptyMap()
        if (!element.isJsonObject) {
            throw AgentConfigurationException("\"$configuration\".$field must be an object of header name to value")
        }
        return element.asJsonObject
            .entrySet()
            .filter { it.value.isJsonPrimitive }
            .associate { (key, value) -> key to value.asString }
    }
}
