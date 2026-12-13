package com.github.piotrszybicki.independentintelijaiplugin.aicodingagent

import com.github.piotrszybicki.independentintelijaiplugin.settings.AuthScheme
import com.github.piotrszybicki.independentintelijaiplugin.settings.WireProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AICodingAgentEndpointTest {
    @Test
    fun `sends the token and content type headers`() {
        val headers = endpoint().headers()

        assertEquals("application/json", headers["content-type"])
        assertEquals("Bearer sk-test", headers["Authorization"])
    }

    @Test
    fun `never sends an anthropic version header`() {
        assertFalse(endpoint().headers().containsKey("anthropic-version"))
    }

    @Test
    fun `accepts a URL whose path matches the protocol`() {
        assertNull(endpoint().validate())
        assertNull(endpoint(url = "https://example.openai.azure.com/openai/v1/responses").validate())
    }

    @Test
    fun `rejects a Messages API URL`() {
        val message = endpoint(url = "https://api.anthropic.com/v1/messages").validate()

        assertNotNull(message)
        assertTrue(message!!.contains("/messages"))
    }

    @Test
    fun `rejects a Chat Completions URL`() {
        val message = endpoint(url = "https://openrouter.ai/api/v1/chat/completions/").validate()

        assertNotNull(message)
        assertTrue(message!!.contains("/chat/completions"))
    }

    @Test
    fun `says nothing about a path it does not recognise`() {
        assertNull(endpoint(url = "https://gateway.internal/ai/v3/complete").validate())
    }

    private fun endpoint(url: String = "https://api.openai.com/v1/responses") =
        AICodingAgentEndpoint(
            url = url,
            token = "sk-test",
            authScheme = AuthScheme.BEARER,
            protocol = WireProtocol.OPENAI_RESPONSES,
            extraHeaders = emptyMap(),
        )
}
