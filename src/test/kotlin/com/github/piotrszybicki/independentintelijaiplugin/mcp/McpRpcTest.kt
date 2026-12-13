package com.github.piotrszybicki.independentintelijaiplugin.mcp

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class McpRpcTest {
    @Test
    fun `request carries id method and optional params`() {
        val params = JsonObject().apply { addProperty("x", 1) }

        val withParams = McpRpc.request(7, "tools/call", params)
        val without = McpRpc.request(8, "ping")

        assertEquals("2.0", withParams.get("jsonrpc").asString)
        assertEquals(7, withParams.get("id").asInt)
        assertEquals("tools/call", withParams.get("method").asString)
        assertEquals(1, withParams.getAsJsonObject("params").get("x").asInt)
        assertFalse(without.has("params"))
    }

    @Test
    fun `notification has no id`() {
        val notification = McpRpc.notification("notifications/initialized")

        assertFalse(notification.has("id"))
        assertEquals("notifications/initialized", notification.get("method").asString)
        assertFalse(notification.has("params"))
    }

    @Test
    fun `resultOf returns the result object`() {
        val response =
            JsonObject().apply {
                add("result", JsonObject().apply { addProperty("ok", true) })
            }

        assertTrue(McpRpc.resultOf(response, "ping").get("ok").asBoolean)
    }

    @Test
    fun `resultOf reports error message and code`() {
        val response =
            JsonObject().apply {
                add(
                    "error",
                    JsonObject().apply {
                        addProperty("message", "boom")
                        addProperty("code", -32000)
                    },
                )
            }

        val failure = assertThrows(McpException::class.java) { McpRpc.resultOf(response, "tools/list") }

        assertEquals("tools/list failed: boom (code -32000)", failure.message)
    }

    @Test
    fun `resultOf falls back when error has no details`() {
        val response = JsonObject().apply { add("error", JsonObject()) }

        val failure = assertThrows(McpException::class.java) { McpRpc.resultOf(response, "m") }

        assertEquals("m failed: no message (code ?)", failure.message)
    }

    @Test
    fun `resultOf fails when neither result nor error is present`() {
        assertThrows(McpException::class.java) { McpRpc.resultOf(JsonObject(), "m") }
    }
}
