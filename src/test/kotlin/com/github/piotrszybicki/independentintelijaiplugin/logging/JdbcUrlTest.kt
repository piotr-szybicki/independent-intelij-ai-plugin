package com.github.piotrszybicki.independentintelijaiplugin.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JdbcUrlTest {
    @Test
    fun `prepare returns empty string for blank input`() {
        assertEquals("", JdbcUrl.prepare("   ", mapOf("a" to "1")))
    }

    @Test
    fun `prepare rejects non mysql urls`() {
        assertThrows(IllegalArgumentException::class.java) {
            JdbcUrl.prepare("jdbc:postgresql://host/db", emptyMap())
        }
    }

    @Test
    fun `prepare appends missing defaults with question mark`() {
        assertEquals(
            "jdbc:mysql://host/db?useSSL=false",
            JdbcUrl.prepare("jdbc:mysql://host/db", mapOf("useSSL" to "false")),
        )
    }

    @Test
    fun `prepare appends missing defaults with ampersand when query exists`() {
        assertEquals(
            "jdbc:mysql://host/db?a=1&b=2",
            JdbcUrl.prepare("jdbc:mysql://host/db?a=1", mapOf("b" to "2")),
        )
    }

    @Test
    fun `prepare keeps existing parameters instead of overriding them`() {
        val url = "jdbc:mysql://host/db?useSSL=true"
        assertEquals(url, JdbcUrl.prepare(url, mapOf("useSSL" to "false")))
    }

    @Test
    fun `prepare fails on unset environment variable`() {
        assertThrows(IllegalArgumentException::class.java) {
            JdbcUrl.prepare("jdbc:mysql://\${env:SURELY_NOT_SET_VAR_12345}/db", emptyMap())
        }
    }

    @Test
    fun `parse splits server url and database`() {
        assertEquals(JdbcUrl("jdbc:mysql://host:3306/", "usage"), JdbcUrl.parse("jdbc:mysql://host:3306/usage"))
    }

    @Test
    fun `parse keeps query on the server url`() {
        assertEquals(
            JdbcUrl("jdbc:mysql://host/?a=1", "db"),
            JdbcUrl.parse("jdbc:mysql://host/db?a=1"),
        )
    }

    @Test
    fun `parse allows missing database`() {
        assertEquals(JdbcUrl("jdbc:mysql://host/", ""), JdbcUrl.parse("jdbc:mysql://host"))
    }

    @Test
    fun `parse rejects wrong prefix, missing host and bad database name`() {
        assertThrows(IllegalArgumentException::class.java) { JdbcUrl.parse("http://host/db") }
        assertThrows(IllegalArgumentException::class.java) { JdbcUrl.parse("jdbc:mysql:///db") }
        assertThrows(IllegalArgumentException::class.java) { JdbcUrl.parse("jdbc:mysql://host/bad-name") }
    }
}
