package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SystemOneHangClassifierTest {
    @Test
    fun `buildRequestBody uses systemone schema with four action criteria`() {
        val body =
            SystemOneHangClassifier.buildRequestBody(
                ShellHangContext(
                    command = "git commit",
                    shellDialect = "PowerShell",
                    idleSeconds = 15,
                    outputTail = "Waiting for input:",
                ),
            )
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals("Decision-1.1", json.get("model").asString)
        val criteria =
            json
                .getAsJsonObject("questions")
                .getAsJsonObject("action")
                .getAsJsonObject("criteria")
        assertEquals(setOf("wait", "send_input", "kill", "ask_user"), criteria.keySet())
    }

    @Test
    fun `parseResponse reads choice and confidence from answers`() {
        val result =
            SystemOneHangClassifier.parseResponse(
                """{"answers":{"action":{"choice":"send_input","confidence":0.92}}}""",
            )
        assertNotNull(result)
        assertEquals(ShellHangDecision.SEND_INPUT, result?.decision)
        assertEquals(0.92, result?.confidence ?: 0.0, 0.001)
    }

    @Test
    fun `parseResponse returns null for unknown choice`() {
        val result =
            SystemOneHangClassifier.parseResponse(
                """{"answers":{"action":{"choice":"unknown"}}}""",
            )
        assertNull(result)
    }
}
