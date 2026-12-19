package com.github.piotrszybicki.independentintelijaiplugin.settings

import com.google.gson.JsonObject

data class UsageDatabaseConfig(
    val url: String,
    val enabled: Boolean,
) {
    val isActive: Boolean get() = enabled && url.isNotBlank()

    fun toJson(): JsonObject =
        JsonObject().apply {
            addProperty(URL, url)
            addProperty(ENABLED, enabled)
        }

    companion object {
        const val SECTION = "usage-database"

        private const val URL = "url"
        private const val ENABLED = "enabled"

        val OFF = UsageDatabaseConfig(url = "", enabled = true)

        fun parse(text: String): UsageDatabaseConfig {
            val entry = JsonConfigSection.parseSection(text, SECTION) ?: return OFF
            val url = JsonConfigSection.stringField(entry, SECTION, URL, "\"$SECTION\".$URL must be a URL in quotes")
            val enabled = JsonConfigSection.booleanField(entry, SECTION, ENABLED)
            return UsageDatabaseConfig(url, enabled)
        }
    }
}
