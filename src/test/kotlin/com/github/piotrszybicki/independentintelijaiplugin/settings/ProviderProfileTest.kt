package com.github.piotrszybicki.independentintelijaiplugin.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderProfileTest {
    @Test
    fun `reads a Foundry deployment as bearer-authenticated Responses`() {
        val profile = ProviderProfile.detect("https://my-resource.services.ai.azure.com/openai/v1/responses")!!

        assertEquals(WireProtocol.OPENAI_RESPONSES, profile.protocol)
        assertEquals(AuthScheme.BEARER, profile.authScheme)
        assertEquals(ThinkingMode.ADAPTIVE, profile.thinking)
    }

    @Test
    fun `falls back to a known host's usual API when the path says nothing`() {
        val profile = ProviderProfile.detect("https://api.openai.com/")!!

        assertEquals(WireProtocol.OPENAI_RESPONSES, profile.protocol)
        assertEquals(AuthScheme.BEARER, profile.authScheme)
    }

    @Test
    fun `says nothing about the token header of an unrecognised host`() {
        val profile = ProviderProfile.detect("https://gateway.internal.example/v1/responses")!!

        assertEquals(WireProtocol.OPENAI_RESPONSES, profile.protocol)
        assertNull(profile.authScheme)
    }

    @Test
    fun `no longer recognises Anthropic or Chat Completions endpoints`() {
        assertNull(ProviderProfile.detect("https://api.anthropic.com/v1/messages"))
        assertNull(ProviderProfile.detect("https://gateway.internal.example/v1/chat/completions"))
    }

    @Test
    fun `detects nothing when neither the host nor the path says anything`() {
        assertNull(ProviderProfile.detect("https://gateway.internal.example/v1/generate"))
        assertNull(ProviderProfile.detect("not a url at all"))
        assertNull(ProviderProfile.detect(""))
    }

    @Test
    fun `matches hosts regardless of case or surrounding space`() {
        val profile = ProviderProfile.detect("  https://API.OPENAI.COM/v1/responses  ")!!

        assertEquals(AuthScheme.BEARER, profile.authScheme)
    }
}
