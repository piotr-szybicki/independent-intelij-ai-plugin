package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

class AskToolTest {
    @Test
    fun `returns the selected answer and passes the question and choices to the user`() {
        val input = JsonParser.parseString("""{"question":"Which?","answers":["One","Two"]}""").asJsonObject
        val result =
            ask(input) { question, answers ->
                assertEquals("Which?", question)
                assertEquals(listOf("One", "Two"), answers)
                answers[1]
            }
        assertEquals("Two", result)
    }

    @Test
    fun `reports cancellation and rejects invalid choices`() {
        val input = JsonParser.parseString("""{"question":"Which?","answers":["One"]}""").asJsonObject
        assertEquals("The user cancelled without answering.", ask(input) { _, _ -> null })
        input.add("answers", JsonParser.parseString("[1]"))
        assertEquals(
            "Error: 'answers' must be a non-empty array of non-empty strings",
            ask(input) { _, _ -> error("unexpected") },
        )
    }

    @Test
    fun `returns a custom answer`() {
        val input = JsonParser.parseString("""{"question":"Which?","answers":["One"]}""").asJsonObject
        assertEquals("Something else", ask(input) { _, _ -> "Something else" })
    }
}
