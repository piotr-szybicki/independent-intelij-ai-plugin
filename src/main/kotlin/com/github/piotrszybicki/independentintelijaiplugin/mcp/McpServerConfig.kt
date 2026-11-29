package com.github.piotrszybicki.independentintelijaiplugin.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class McpServerConfig(
    val name: String,
    val command: String? = null,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val tools: List<String>? = null,
    val enabled: Boolean = true,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
) {
    val isStdio: Boolean get() = !command.isNullOrBlank()

    val target: String get() = if (isStdio) (listOf(command) + args).joinToString(" ") else url.orEmpty()

    fun resolved(): McpServerConfig =
        copy(
            command = command?.let(::expandEnv),
            args = args.map(::expandEnv),
            env = env.mapValues { expandEnv(it.value) },
            url = url?.let(::expandEnv),
            headers = headers.mapValues { expandEnv(it.value) },
        )

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 60

        private val ENV_REFERENCE = Regex("""\$\{env:([A-Za-z_][A-Za-z0-9_]*)}""")

        private fun expandEnv(value: String): String =
            ENV_REFERENCE.replace(value) { match ->
                val variable = match.groupValues[1]
                System.getenv(variable)
                    ?: throw McpConfigException(
                        "the environment variable $variable is not set in the IDE's environment",
                    )
            }

        /** Read only the MCP section of the shared agent configuration file. */
        fun parseSettings(text: String): List<McpServerConfig> {
            if (text.isBlank()) return emptyList()
            val root =
                try {
                    JsonParser.parseString(text)
                } catch (e: Exception) {
                    throw McpConfigException("not valid JSON: ${e.message}")
                }
            if (!root.isJsonObject) throw McpConfigException("expected a JSON object at the top level")
            val section = root.asJsonObject.get("mcpServers") ?: return emptyList()
            return try {
                parseAll(JsonObject().apply { add("mcpServers", section) }.toString())
            } catch (e: McpConfigException) {
                throw e
            } catch (e: Exception) {
                throw McpConfigException("invalid MCP configuration: ${e.message}")
            }
        }

        fun parseAll(text: String): List<McpServerConfig> {
            if (text.isBlank()) return emptyList()

            val root =
                try {
                    JsonParser.parseString(text)
                } catch (e: Exception) {
                    throw McpConfigException("not valid JSON: ${e.message}")
                }
            if (root == null || !root.isJsonObject) {
                throw McpConfigException("expected a JSON object at the top level")
            }

            val obj = root.asJsonObject
            val wrapped = obj.get("mcpServers")
            val entries =
                when {
                    wrapped == null -> obj
                    wrapped.isJsonObject -> wrapped.asJsonObject
                    else -> throw McpConfigException("\"mcpServers\" must be an object of server name to configuration")
                }

            return entries.entrySet().map { (name, element) ->
                if (!element.isJsonObject) {
                    throw McpConfigException("\"$name\" must be an object")
                }
                parseOne(name, element.asJsonObject)
            }
        }

        private fun parseOne(
            name: String,
            entry: JsonObject,
        ): McpServerConfig {
            val command = entry.get("command")?.asString?.takeIf { it.isNotBlank() }
            val url = entry.get("url")?.asString?.takeIf { it.isNotBlank() }
            if (command == null && url == null) {
                throw McpConfigException(
                    "\"$name\" needs either a \"command\" (local process) or a \"url\" (remote server)",
                )
            }
            if (command != null && url != null) {
                throw McpConfigException("\"$name\" has both \"command\" and \"url\"; a server is one or the other")
            }

            val enabled = entry.get("enabled")?.asBoolean ?: entry.get("disabled")?.asBoolean?.not() ?: true

            return McpServerConfig(
                name = name,
                command = command,
                args = entry.getAsJsonArray("args")?.map { it.asString }.orEmpty(),
                env = stringMap(name, entry, "env"),
                url = url,
                headers = stringMap(name, entry, "headers"),
                tools = entry.get("tools")?.let { value ->
                    if (!value.isJsonArray || value.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) {
                        throw McpConfigException("\"$name\".tools must be an array of tool names")
                    }
                    value.asJsonArray.map { it.asString }.distinct()
                },
                enabled = enabled,
                timeoutSeconds = (entry.get("timeoutSeconds")?.asInt ?: DEFAULT_TIMEOUT_SECONDS).coerceIn(1, 600),
            )
        }

        private fun stringMap(
            server: String,
            entry: JsonObject,
            field: String,
        ): Map<String, String> {
            val element = entry.get(field) ?: return emptyMap()
            if (!element.isJsonObject) throw McpConfigException("\"$server\".$field must be an object of name to value")
            return element.asJsonObject.entrySet().associate { (key, value) -> key to value.asString }
        }
    }
}
