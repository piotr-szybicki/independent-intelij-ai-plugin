package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class CappedTextTest {
    @Test
    fun `format returns text unchanged when within limit`() {
        assertEquals("abc", CappedText.format("abc", 3, "narrow"))
    }

    @Test
    fun `format truncates at last full line and appends notice`() {
        assertEquals(
            "line1\n\n[TRUNCATED at 8 characters -- narrow it to see the rest]",
            CappedText.format("line1\nline2\nline3", 8, "narrow it"),
        )
    }
}
