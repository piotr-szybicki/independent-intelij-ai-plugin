package com.github.piotrszybicki.independentintelijaiplugin.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FindInFilesConfigTest {
    @Test
    fun `blocks configured phrases case-insensitively and ignores substrings`() {
        val config = FindInFilesConfig(listOf("public", "fun"))
        assertEquals("public", config.blocking("PUBLIC"))
        assertEquals("fun", config.blocking("  fun  "))
        assertNull(config.blocking("public class"))
        assertNull(config.blocking(""))
        assertNull(FindInFilesConfig.DEFAULT.blocking("public"))
    }
}
