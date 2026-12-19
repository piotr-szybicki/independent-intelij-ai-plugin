package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal object JsonConfigSection {
    fun parseSection(
        text: String,
        sectionName: String,
    ): JsonObject? {
        if (text.isBlank()) return null

        val root =
            try {
                JsonParser.parseString(text)
            } catch (e: Exception) {
                throw AgentConfigurationException("not valid JSON: ${e.message}")
            }
        if (root == null || root.isJsonNull || !root.isJsonObject) return null

        val section = root.asJsonObject.get(sectionName) ?: return null
        if (!section.isJsonObject) {
            throw AgentConfigurationException("\"$sectionName\" must be an object")
        }
        return section.asJsonObject
    }

    fun stringField(
        entry: JsonObject,
        sectionName: String,
        fieldName: String,
        errorMessage: String = "\"$sectionName\".$fieldName must be a string",
    ): String =
        entry
            .get(fieldName)
            ?.let {
                if (it.isJsonPrimitive) {
                    it.asString.trim()
                } else {
                    throw AgentConfigurationException(errorMessage)
                }
            }.orEmpty()

    fun booleanField(
        entry: JsonObject,
        sectionName: String,
        fieldName: String,
        defaultValue: Boolean = true,
    ): Boolean =
        entry.get(fieldName)?.let {
            when (
                it
                    .takeIf { element -> element.isJsonPrimitive }
                    ?.asString
                    ?.trim()
                    ?.lowercase()
            ) {
                "true", "yes", "on" -> true
                "false", "no", "off" -> false
                else -> throw AgentConfigurationException("\"$sectionName\".$fieldName must be true or false")
            }
        } ?: defaultValue
}
