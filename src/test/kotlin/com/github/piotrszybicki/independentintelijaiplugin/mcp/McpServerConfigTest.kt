package com.github.piotrszybicki.independentintelijaiplugin.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class McpServerConfigTest {
    @Test
    fun `stdio server is detected by command and target joins command and args`() {
        val config = McpServerConfig(name = "s", command = "npx", args = listOf("-y", "server"))

        assertTrue(config.isStdio)
        assertEquals("npx -y server", config.target)
    }

    @Test
    fun `http server target is the url`() {
        val config = McpServerConfig(name = "s", url = "https://example.com/mcp")

        assertFalse(config.isStdio)
        assertEquals("https://example.com/mcp", config.target)
    }

    @Test
    fun `blank command is not stdio and target is empty without url`() {
        val config = McpServerConfig(name = "s", command = "  ")

        assertFalse(config.isStdio)
        assertEquals("", config.target)
    }

    @Test
    fun `resolved leaves values without references untouched`() {
        val config =
            McpServerConfig(
                name = "s",
                command = "cmd",
                args = listOf("a"),
                env = mapOf("K" to "v"),
                url = "http://x",
                headers = mapOf("H" to "h"),
            )

        assertEquals(config, config.resolved())
    }

    @Test
    fun `resolved fails when an environment variable is missing`() {
        val config = McpServerConfig(name = "s", command = "cmd", args = listOf("\${env:SURELY_NOT_SET_VAR_12345}"))

        val failure = assertThrows(McpConfigException::class.java) { config.resolved() }

        assertTrue(failure.message!!.contains("SURELY_NOT_SET_VAR_12345"))
    }

    @Test
    fun `defaults are enabled with default timeout`() {
        val config = McpServerConfig(name = "s")

        assertTrue(config.enabled)
        assertEquals(McpServerConfig.DEFAULT_TIMEOUT_SECONDS, config.timeoutSeconds)
    }
}
