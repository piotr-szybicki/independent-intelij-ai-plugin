package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.HistoryCompaction
import java.util.Locale

internal object ChatTokenFormatter {
    data class CompactionPresentation(
        val summary: String,
        val details: String,
    )

    fun format(count: Int): String =
        when {
            count < 1_000 -> count.toString()
            count < 1_000_000 -> "%.1fk".format(Locale.ROOT, count / 1_000.0)
            else -> "%.2fM".format(Locale.ROOT, count / 1_000_000.0)
        }

    fun thinkingHeadline(summary: String): String {
        val line =
            summary
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
        return if (line.length <= 90) line else line.take(89).trimEnd() + "…"
    }

    fun compactionDetails(result: HistoryCompaction.Result): CompactionPresentation {
        val what =
            buildList {
                if (result.evicted > 0) add("${result.evicted} old tool result(s)")
                if (result.summarized) add("${result.summarizedMessages} earlier message(s)")
            }.joinToString(" and ")
        val summary = "freed ~${format(result.freedTokens)} tokens from $what"
        val details =
            buildString {
                append(
                    "The conversation had grown to roughly ${"%,d".format(
                        Locale.ROOT,
                        result.beforeTokens,
                    )} tokens, ",
                )
                if (result.evicted > 0) {
                    append("so the output of the ${result.evicted} oldest tool call(s) was replaced with a note ")
                    append("saying what had been there")
                }
                if (result.summarized) {
                    if (result.evicted > 0) {
                        append(", and that was not enough on its own, so ")
                    } else {
                        append("and none of it was old tool output that could simply be dropped, so ")
                    }
                    append("the model was asked to summarise the ${result.summarizedMessages} oldest ")
                    append("message(s) and the summary was put in their place")
                }
                append(", bringing it to about ${"%,d".format(Locale.ROOT, result.afterTokens)}.\n\n")
                if (result.summarized) {
                    append("Summarising cost an extra request, and it is lossy: exact file contents, ")
                    append("line numbers and wording from the early part of the conversation are no longer ")
                    append("available to the model, only the summary's description of them. ")
                } else {
                    append("Only tool output was dropped, and only from the older part of the conversation -- ")
                    append("nothing you or the model wrote, and nothing from the last few calls. ")
                }
                append("This chat still shows all of it; it is the copy sent with each request that shrank.\n\n")
                append("The threshold is the context window on the settings page.")
            }
        return CompactionPresentation(summary, details)
    }
}
