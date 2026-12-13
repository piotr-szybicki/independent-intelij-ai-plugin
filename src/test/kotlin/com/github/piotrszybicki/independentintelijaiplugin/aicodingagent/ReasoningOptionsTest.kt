package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.settings.Effort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReasoningOptionsTest {
    @Test
    fun `spells every effort level the way the API does`() {
        val wire = Effort.entries.mapNotNull { it.wireValue }

        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), wire)
    }

    @Test
    fun `omits reasoning from the Responses request`() {
        val body =
            OpenAiProtocol.responsesRequest(
                "gpt-5.3-codex",
                8000,
                null,
                listOf(ChatMessage.text("user", "hi")),
                emptyList(),
            )
        assertFalse(body.has("reasoning"))
    }
}
