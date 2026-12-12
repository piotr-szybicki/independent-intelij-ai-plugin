package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineRangeTest {
    @Test
    fun `empty text has no lines`() {
        val range = LineRange("")

        assertEquals(0, range.lineCount)
        assertFalse(range.endsWithNewline)
    }

    @Test
    fun `trailing newline does not create an extra line`() {
        val range = LineRange("a\nb\n")

        assertEquals(listOf("a", "b"), range.lines)
        assertTrue(range.endsWithNewline)
    }

    @Test
    fun `text without trailing newline keeps its last line`() {
        val range = LineRange("a\nb")

        assertEquals(listOf("a", "b"), range.lines)
        assertFalse(range.endsWithNewline)
    }

    @Test
    fun `startOffset counts the characters of earlier lines including newlines`() {
        val range = LineRange("ab\ncde\nf")

        assertEquals(0, range.startOffset(1))
        assertEquals(3, range.startOffset(2))
        assertEquals(7, range.startOffset(3))
    }

    @Test
    fun `startOffset is capped at the text length`() {
        val range = LineRange("a\nb\n")

        assertEquals(4, range.startOffset(3))
    }
}
