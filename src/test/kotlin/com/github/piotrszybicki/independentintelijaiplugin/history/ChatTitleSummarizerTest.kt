package com.github.piotrszybicki.independentintelijaiplugin.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTitleSummarizerTest {
    @Test
    fun `buildExcerpt includes user and assistant messages and skips tool rows`() {
        val transcript =
            listOf(
                StoredRow(StoredRow.USER, text = "Refactor the login flow to use PKCE"),
                StoredRow(StoredRow.TOOL, text = "read_project_file AuthController.kt"),
                StoredRow(StoredRow.ASSISTANT, text = "I'll update AuthController to generate a PKCE verifier."),
            )

        val excerpt = ChatTitleSummarizer.buildExcerpt(transcript)

        assertTrue(excerpt.contains("User:\nRefactor the login flow to use PKCE"))
        assertTrue(excerpt.contains("Assistant:\nI'll update AuthController"))
        assertTrue(!excerpt.contains("read_project_file"))
    }

    @Test
    fun `buildExcerpt notes sub-conversation and agent context`() {
        val transcript = listOf(StoredRow(StoredRow.USER, text = "Review the SQL query"))

        val agentExcerpt = ChatTitleSummarizer.buildExcerpt(transcript, agentName = "reviewer", isSubChat = true)
        val subChatExcerpt = ChatTitleSummarizer.buildExcerpt(transcript, agentName = null, isSubChat = true)

        assertTrue(agentExcerpt.contains("@reviewer"))
        assertTrue(subChatExcerpt.contains("sub-conversation"))
    }

    @Test
    fun `buildExcerpt returns empty string when there are no user or assistant messages`() {
        val transcript = listOf(StoredRow(StoredRow.ERROR, text = "Something failed"))

        assertEquals("", ChatTitleSummarizer.buildExcerpt(transcript))
    }

    @Test
    fun `sanitizeTitle strips quotes, prefixes, markdown, trailing periods, and extra lines`() {
        assertEquals(
            "Refactor login flow for PKCE",
            ChatTitleSummarizer.sanitizeTitle("Title: \"Refactor login flow for PKCE.\"\nExtra explanation"),
        )
        assertEquals(
            "Fix history panel sub-chat styling",
            ChatTitleSummarizer.sanitizeTitle("## Sub-chat: `Fix   history panel sub-chat styling.`"),
        )
        assertNull(ChatTitleSummarizer.sanitizeTitle("   \n\"\"  "))
    }

    @Test
    fun `sanitizeTitle clamps overly long titles`() {
        val longTitle = "A".repeat(ChatHistoryService.MAX_TITLE_LENGTH + 20)
        val sanitized = ChatTitleSummarizer.sanitizeTitle(longTitle)!!

        assertEquals(ChatHistoryService.MAX_TITLE_LENGTH, sanitized.length)
        assertTrue(sanitized.endsWith("…"))
    }
}
