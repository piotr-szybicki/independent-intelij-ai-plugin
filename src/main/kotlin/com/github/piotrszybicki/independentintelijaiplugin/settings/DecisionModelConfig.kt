package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.github.piotrszybicki.independentintelijaiplugin.tools.SystemOneHangClassifier
import com.google.gson.JsonParser

data class DecisionModelConfig(
    val url: String = "",
    val token: String = "",
    val model: String = SystemOneHangClassifier.DEFAULT_MODEL,
) {
    val isConfigured: Boolean
        get() = url.isNotBlank() && resolvedToken().isNotBlank()

    fun resolvedToken(env: (String) -> String? = System::getenv): String {
        val trimmed = token.trim()
        return if (trimmed.startsWith('$') && trimmed.length > 1) {
            env(trimmed.substring(1))?.trim().orEmpty()
        } else {
            trimmed
        }
    }

    companion object {
        internal const val SECTION = "decision-model"
        val OFF = DecisionModelConfig()

        fun parse(text: String): DecisionModelConfig {
            if (text.isBlank()) return OFF
            val root =
                try {
                    JsonParser.parseString(text)
                } catch (_: Exception) {
                    return OFF
                }
            if (root == null || !root.isJsonObject) return OFF
            val section = root.asJsonObject.get(SECTION) ?: return OFF
            if (!section.isJsonObject) {
                throw AgentConfigurationException("\"$SECTION\" must be an object")
            }
            val obj = section.asJsonObject
            val url =
                obj
                    .get("url")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.trim()
                    .orEmpty()
            val token =
                obj
                    .get("token")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.trim()
                    .orEmpty()
            val model =
                obj
                    .get("model")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: SystemOneHangClassifier.DEFAULT_MODEL
            return DecisionModelConfig(url = url, token = token, model = model)
        }
    }
}
