package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.HistoryCompaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTokenFormatterTest {
    @Test
    fun `formats token counts across unit thresholds`() {
        assertEquals("0", ChatTokenFormatter.format(0))
        assertEquals("999", ChatTokenFormatter.format(999))
        assertEquals("1.5k", ChatTokenFormatter.format(1_500))
        assertEquals("1.25M", ChatTokenFormatter.format(1_250_000))
    }

    @Test
    fun `extracts first non-blank line for thinking headline and truncates over 90 chars`() {
        assertEquals("Short thought", ChatTokenFormatter.thinkingHeadline("\n   \n  Short thought \nMore"))
        val longLine = "a".repeat(100)
        val headline = ChatTokenFormatter.thinkingHeadline(longLine)
        assertEquals(90, headline.length)
        assertTrue(headline.endsWith("…"))
    }

    @Test
    fun `describes eviction and summarization in compaction details`() {
        val evictedAndSummarized =
            HistoryCompaction.Result(
                evicted = 3,
                beforeTokens = 100_000,
                afterTokens = 40_000,
                summarizedMessages = 6,
            )

        val presentation = ChatTokenFormatter.compactionDetails(evictedAndSummarized)

        assertEquals(
            "freed ~60.0k tokens from 3 old tool result(s) and 6 earlier message(s)",
            presentation.summary,
        )
        assertTrue(presentation.details.contains("100,000 tokens"))
        assertTrue(presentation.details.contains("summarise the 6 oldest message(s)"))
        assertTrue(presentation.details.contains("Summarising cost an extra request"))
    }
}
