package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.AICodingAgentTool
import com.google.gson.JsonArray
import com.google.gson.JsonObject

class WebFetchTool : AICodingAgentTool {
    override val name = "web_fetch"
    override val description = "Fetch a public HTTPS page without authentication and return its visible text."
    override val inputSchema =
        JsonObject().apply {
            addProperty("type", "object")
            add(
                "properties",
                JsonObject().apply {
                    add(
                        "url",
                        JsonObject().apply {
                            addProperty("type", "string")
                            addProperty("description", "Public HTTPS address to fetch.")
                        },
                    )
                },
            )
            add("required", JsonArray().apply { add("url") })
        }

    override fun execute(input: JsonObject): String {
        val url = input.get("url")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        if (url.isNullOrBlank()) return "Error: url must be a non-empty HTTPS address."
        return try {
            val page = WebFetch.fetch(url)
            "Source: ${page.url}\n\n${page.text}"
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            "Error: ${e.message ?: "Unable to fetch page."}"
        } catch (e: Exception) {
            "Error: ${e.message ?: "Unable to fetch page."}"
        }
    }
}
