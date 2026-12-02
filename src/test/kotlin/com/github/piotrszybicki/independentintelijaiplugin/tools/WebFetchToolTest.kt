package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFetchToolTest {
    @Test
    fun `extracts text and removes non-content elements`() {
        val html =
            "<html><head><title>Hidden</title><style>body{color:red}</style></head>" +
                "<body><h1>Hello &amp; welcome</h1><script>secret()</script><p>World</p></body></html>"
        val text = WebFetch.extractText(html.toByteArray(), "text/html", null, "https://example.com")
        assertTrue(text.contains("Hello & welcome"))
        assertTrue(text.contains("World"))
        assertTrue(!text.contains("secret") && !text.contains("color:red") && !text.contains("Hidden"))
    }

    @Test
    fun `plain text is not parsed as HTML`() {
        val text = WebFetch.extractText("Use <tag> literally".toByteArray(), "text/plain", null, "https://example.com")
        assertEquals("Use <tag> literally", text)
    }

    @Test
    fun `rejects invalid URLs before making a request`() {
        val tool = WebFetchTool()
        listOf("http://example.com", "https://user:password@example.com", "https://127.0.0.1").forEach { url ->
            val result = tool.execute(JsonObject().apply { addProperty("url", url) })
            assertTrue(result, result.startsWith("Error:"))
        }
    }
}
