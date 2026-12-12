package com.github.piotrszybicki.independentintelijaiplugin.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SummarizerConfigTest {
    @Test
    fun `describe falls back to the chat provider and its own model when unset`() {
        assertEquals("that provider's own model via the provider this chat is on", SummarizerConfig.DEFAULT.describe())
    }

    @Test
    fun `describe names the configured model and provider`() {
        val config = SummarizerConfig.DEFAULT.copy(configurationName = "Anthropic", model = "claude-haiku")

        assertEquals("claude-haiku via Anthropic", config.describe())
    }

    @Test
    fun `describe treats blank names as unset`() {
        val config = SummarizerConfig.DEFAULT.copy(configurationName = "  ", model = " ")

        assertEquals(SummarizerConfig.DEFAULT.describe(), config.describe())
    }

    @Test
    fun `default uses the documented limits`() {
        assertEquals(SummarizerConfig.DEFAULT_MAX_TOKENS, SummarizerConfig.DEFAULT.maxTokens)
        assertEquals(SummarizerConfig.DEFAULT_MIN_INPUT_TOKENS, SummarizerConfig.DEFAULT.minInputTokens)
        assertEquals(ThinkingMode.OFF, SummarizerConfig.DEFAULT.thinking)
    }
}
