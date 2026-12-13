package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSummaryTest {
    private fun json(vararg entries: Pair<String, String>) =
        JsonObject().apply { entries.forEach { (key, value) -> addProperty(key, value) } }

    @Test
    fun `summarize prefers well known keys over earlier ones`() {
        assertEquals("a.kt", ToolSummary.summarize(json("zzz" to "other", "path" to "a.kt")))
    }

    @Test
    fun `summarize falls back to the first primitive and ignores nested values`() {
        val input =
            JsonObject().apply {
                add("list", JsonArray())
                addProperty("count", 3)
            }

        assertEquals("3", ToolSummary.summarize(input))
    }

    @Test
    fun `summarize is empty when there is nothing to show`() {
        assertEquals("", ToolSummary.summarize(JsonObject()))
    }

    @Test
    fun `summarize flattens newlines and trims`() {
        assertEquals("a b", ToolSummary.summarize(json("query" to "  a\nb  ")))
    }

    @Test
    fun `summarize shortens long values to 70 characters`() {
        val summary = ToolSummary.summarize(json("text" to "x".repeat(100)))

        assertEquals(70, summary.length)
        assertTrue(summary.endsWith("\u2026"))
    }

    @Test
    fun `truncate keeps short text and cuts long text with a count`() {
        assertEquals("abc", ToolSummary.truncate("abc", 3))
        assertEquals("ab\n\u2026 (3 more characters)", ToolSummary.truncate("abcde", 2))
    }

    @Test
    fun `details shows the input and appends the result only when present`() {
        val input = json("path" to "a.kt")

        assertTrue(ToolSummary.details(input, "  ").trimEnd().endsWith("}"))
        assertTrue(ToolSummary.details(input, "done").endsWith("\n\ndone"))
    }
}
