package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PsiTargetSchemaTest {
    @Test
    fun `schema requires path line and symbol`() {
        val schema = PsiTargetSchema.create("the symbol")

        assertEquals("object", schema.get("type").asString)
        val properties = schema.getAsJsonObject("properties")
        assertEquals("string", properties.getAsJsonObject("path").get("type").asString)
        assertEquals("integer", properties.getAsJsonObject("line").get("type").asString)
        assertEquals("the symbol", properties.getAsJsonObject("symbol").get("description").asString)
        assertEquals(listOf("path", "line", "symbol"), schema.getAsJsonArray("required").map { it.asString })
        assertFalse(properties.has("occurrence"))
    }

    @Test
    fun `schema can add occurrence and extra properties`() {
        val schema =
            PsiTargetSchema.create(
                symbolDescription = "s",
                includeOccurrence = true,
                extraProperties = mapOf("newName" to ("string" to "The new name")),
                extraRequired = listOf("newName"),
            )

        val properties = schema.getAsJsonObject("properties")
        assertTrue(properties.has("occurrence"))
        assertEquals("The new name", properties.getAsJsonObject("newName").get("description").asString)
        assertEquals(
            listOf("path", "line", "symbol", "newName"),
            schema.getAsJsonArray("required").map { it.asString },
        )
    }
}
