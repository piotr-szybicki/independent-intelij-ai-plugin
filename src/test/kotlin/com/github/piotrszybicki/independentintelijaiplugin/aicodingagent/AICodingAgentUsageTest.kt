package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import org.junit.Assert.assertEquals
import org.junit.Test

class AICodingAgentUsageTest {
    @Test
    fun `promptTokens sums fresh and cached input`() {
        val usage =
            AICodingAgentUsage(
                input_tokens = 1,
                output_tokens = 100,
                cache_creation_input_tokens = 2,
                cache_read_input_tokens = 3,
            )

        assertEquals(6, usage.promptTokens)
    }
}
