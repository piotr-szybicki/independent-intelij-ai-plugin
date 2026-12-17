package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.settings.AgentConfiguration
import com.github.piotrszybicki.independentintelijaiplugin.settings.Effort
import com.github.piotrszybicki.independentintelijaiplugin.settings.ThinkingMode

data class ReasoningOptions(
    val effort: Effort,
    val thinking: ThinkingMode,
) {
    companion object {
        val PROVIDER_DEFAULT = ReasoningOptions(Effort.PROVIDER_DEFAULT, ThinkingMode.PROVIDER_DEFAULT)

        fun from(configuration: AgentConfiguration): ReasoningOptions =
            ReasoningOptions(configuration.effort, configuration.thinking)
    }
}
