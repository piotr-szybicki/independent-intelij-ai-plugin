package com.github.piotrszybicki.independentintelijaiplugin.mcp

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
    }
}
