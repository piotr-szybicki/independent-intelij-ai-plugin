package com.github.piotrszybicki.independentintelijaiplugin.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class McpClientTest {
    private fun block(
        type: String,
        vararg fields: Pair<String, String>,
    ) = JsonObject().apply {
        addProperty("type", type)
        fields.forEach { (key, value) -> addProperty(key, value) }
    }

    private fun result(
        vararg blocks: JsonObject,
        isError: Boolean? = null,
    ) = JsonObject().apply {
        add("content", JsonArray().apply { blocks.forEach(::add) })
        isError?.let { addProperty("isError", it) }
    }

    @Test
    fun `text blocks are joined with blank lines`() {
        val rendered = McpClient.renderResult(result(block("text", "text" to "one"), block("text", "text" to "two")))

        assertEquals("one\n\ntwo", rendered)
    }

    @Test
    fun `error results are prefixed`() {
        assertEquals("Error: boom", McpClient.renderResult(result(block("text", "text" to "boom"), isError = true)))
    }

    @Test
    fun `empty result says the tool returned nothing`() {
        assertEquals("(the tool returned no content)", McpClient.renderResult(JsonObject()))
    }

    @Test
    fun `structured content is used when there is no text`() {
        val structured = JsonObject().apply { addProperty("answer", 42) }
        val response = JsonObject().apply { add("structuredContent", structured) }

        assertEquals("{\"answer\":42}", McpClient.renderResult(response))
    }

    @Test
    fun `image and audio blocks are described rather than embedded`() {
        val image = block("image", "mimeType" to "image/png", "data" to "A".repeat(400))

        assertEquals(
            "[image: image/png, ~300 bytes -- this client cannot show it]",
            McpClient.renderResult(result(image)),
        )
    }

    @Test
    fun `resources render their text, or a binary marker`() {
        val withText =
            JsonObject().apply {
                addProperty("type", "resource")
                add(
                    "resource",
                    JsonObject().apply {
                        addProperty("uri", "file:///a")
                        addProperty("text", "body")
                    },
                )
            }
        val binary =
            JsonObject().apply {
                addProperty("type", "resource")
                add("resource", JsonObject().apply { addProperty("uri", "file:///b") })
            }

        assertEquals(
            "file:///a:\nbody\n\n[binary resource: file:///b]",
            McpClient.renderResult(result(withText, binary)),
        )
    }

    @Test
    fun `resource links render their uri`() {
        assertEquals(
            "[resource: http://x]",
            McpClient.renderResult(result(block("resource_link", "uri" to "http://x"))),
        )
    }

    @Test
    fun `very long output is truncated with a count of what was dropped`() {
        val rendered = McpClient.renderResult(result(block("text", "text" to "x".repeat(30_100))))

        assertTrue(rendered.endsWith("[TRUNCATED: 100 more characters omitted]"))
        assertTrue(rendered.startsWith("x".repeat(30_000) + "\n\n"))
    }

    @Test
    fun `calling a tool before connecting fails`() {
        val client = McpClient(McpServerConfig(name = "s", command = "cmd"), null)

        val failure = assertThrows(McpException::class.java) { client.callTool("t", JsonObject()) }

        assertEquals("not connected", failure.message)
    }

    @Test
    fun `server info defaults to the configured name and close is safe when not connected`() {
        val client = McpClient(McpServerConfig(name = "my-server", command = "cmd"), null)

        assertEquals("my-server", client.serverInfo)
        client.close()
    }
}
