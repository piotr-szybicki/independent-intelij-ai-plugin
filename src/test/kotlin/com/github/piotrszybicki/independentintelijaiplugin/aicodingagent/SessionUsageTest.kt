package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionUsageTest {
    @Test
    fun `empty usage has no requests and no cache hit rate`() {
        val usage = SessionUsage()

        assertTrue(usage.isEmpty)
        assertEquals(0, usage.totalInputTokens)
        assertNull(usage.cacheHitRate)
    }

    @Test
    fun `adding a reported usage accumulates every counter and counts the request`() {
        val first =
            AICodingAgentUsage(
                input_tokens = 10,
                output_tokens = 5,
                cache_creation_input_tokens = 20,
                cache_read_input_tokens = 70,
            )
        val second =
            AICodingAgentUsage(
                input_tokens = 1,
                output_tokens = 2,
                cache_creation_input_tokens = 3,
                cache_read_input_tokens = 4,
            )

        val total = SessionUsage() + first + second

        assertEquals(SessionUsage(11, 7, 23, 74, 2), total)
        assertFalse(total.isEmpty)
        assertEquals(108, total.totalInputTokens)
    }

    @Test
    fun `cache hit rate is the share of input served from cache`() {
        val usage = SessionUsage(inputTokens = 10, cacheWriteTokens = 20, cacheReadTokens = 70, requests = 1)

        assertEquals(0.7, usage.cacheHitRate!!, 1e-9)
    }
}
