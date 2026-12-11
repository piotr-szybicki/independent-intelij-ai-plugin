package com.github.piotrszybicki.independentintelijaiplugin.settings

data class SummarizerConfig(
    val configurationName: String,
    val model: String,
    val maxTokens: Int,
    val minInputTokens: Int,
    val thinking: ThinkingMode,
    val prompt: String,
) {
    fun describe(): String {
        val where = configurationName.takeIf { it.isNotBlank() } ?: "the provider this chat is on"
        val what = model.takeIf { it.isNotBlank() } ?: "that provider's own model"
        return "$what via $where"
    }

    companion object {
        const val DEFAULT_MAX_TOKENS = 1500
        const val DEFAULT_MIN_INPUT_TOKENS = 400
        val DEFAULT_THINKING = ThinkingMode.OFF

        val DEFAULT =
            SummarizerConfig(
                configurationName = "",
                model = "",
                maxTokens = DEFAULT_MAX_TOKENS,
                minInputTokens = DEFAULT_MIN_INPUT_TOKENS,
                thinking = DEFAULT_THINKING,
                prompt = "",
            )
    }
}
