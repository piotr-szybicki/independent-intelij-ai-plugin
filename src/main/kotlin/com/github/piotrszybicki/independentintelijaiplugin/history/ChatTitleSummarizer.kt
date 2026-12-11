package com.github.piotrszybicki.independentintelijaiplugin.history

import com.github.piotrszybicki.independentintelijaiplugin.tools.SummarizeTool
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project

internal class ChatTitleSummarizer(
    project: Project,
    private val summarizeTool: SummarizeTool = SummarizeTool(project),
) {
    private val log = Logger.getInstance(ChatTitleSummarizer::class.java)

    fun summarize(
        chat: StoredChat,
        fallbackConfiguration: String = "",
    ): Result<String> {
        val excerpt =
            buildExcerpt(
                transcript = chat.transcript,
                agentName = chat.agent?.agentName,
                isSubChat = chat.historyParentId != null,
            )
        if (excerpt.isBlank()) {
            return Result.failure(IllegalStateException("Conversation has no messages to summarize."))
        }

        return runCatching {
            val raw =
                summarizeTool.summarizeText(
                    systemPrompt = TITLE_SYSTEM_PROMPT,
                    request = excerpt,
                    conversationId = chat.id,
                    chatConfiguration = chat.configurationName.orEmpty().ifBlank { fallbackConfiguration },
                    maxTokens = TITLE_MAX_TOKENS,
                    includeConfiguredPrompt = false,
                )
            sanitizeTitle(raw) ?: error("Summarizer returned an empty title.")
        }.onFailure { error ->
            log.info("Could not summarize title for chat ${chat.id}: ${error.message}")
        }
    }

    companion object {
        private const val TITLE_MAX_TOKENS = 128
        private const val MAX_MESSAGES = 6
        private const val MAX_MESSAGE_CHARS = 800
        private const val MAX_EXCERPT_CHARS = 3_500

        private val LEADING_PREFIXES =
            listOf(
                "title:",
                "summary:",
                "conversation title:",
                "sub-chat:",
                "subchat:",
            )

        private val TITLE_SYSTEM_PROMPT =
            """
            You write clear, descriptive titles for coding assistant conversations shown in a history list.

            Summarize the user's main goal or topic in 3 to 8 words (maximum 60 characters).
            Return ONLY the title on a single line:
            - No surrounding quotes, markdown formatting, or bullet points.
            - No prefixes like "Title:", "Summary:", "Sub-chat:", or "@agent".
            - No trailing period.
            - Be specific about the concrete task, bug, feature, or file/topic discussed.
            """.trimIndent()

        fun buildExcerpt(
            transcript: List<StoredRow>,
            agentName: String? = null,
            isSubChat: Boolean = false,
        ): String {
            val relevant =
                transcript
                    .filter { (it.kind == StoredRow.USER || it.kind == StoredRow.ASSISTANT) && it.text.isNotBlank() }
                    .take(MAX_MESSAGES)
            if (relevant.isEmpty()) return ""

            return buildString {
                if (agentName != null) {
                    appendLine("Context: delegated sub-conversation with @$agentName.")
                } else if (isSubChat) {
                    appendLine("Context: follow-up sub-conversation branched from a parent chat.")
                }
                for (row in relevant) {
                    val speaker = if (row.kind == StoredRow.USER) "User" else "Assistant"
                    val trimmed = row.text.trim()
                    val body =
                        if (trimmed.length > MAX_MESSAGE_CHARS) {
                            trimmed.take(MAX_MESSAGE_CHARS) + "…"
                        } else {
                            trimmed
                        }
                    val block = "$speaker:\n$body\n\n"
                    if (length + block.length > MAX_EXCERPT_CHARS && isNotEmpty()) break
                    append(block)
                }
            }.trim()
        }

        fun sanitizeTitle(raw: String): String? {
            val firstLine =
                raw
                    .lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() }
                    ?: return null

            var cleaned =
                firstLine
                    .trimStart('#', '>', '-', '*', '•', ' ')
                    .trim()
                    .trim('"', '\'', '`', '“', '”')
                    .trim()

            for (prefix in LEADING_PREFIXES) {
                if (cleaned.startsWith(prefix, ignoreCase = true)) {
                    cleaned =
                        cleaned
                            .drop(prefix.length)
                            .trim()
                            .trim('"', '\'', '`', '“', '”')
                            .trim()
                }
            }

            cleaned =
                cleaned
                    .replace(Regex("\\s+"), " ")
                    .trimEnd('.', ' ')
                    .trim()

            if (cleaned.isEmpty()) return null
            val maxLen = ChatHistoryService.MAX_TITLE_LENGTH
            return if (cleaned.length > maxLen) {
                cleaned.take(maxLen - 1).trimEnd() + "…"
            } else {
                cleaned
            }
        }
    }
}
