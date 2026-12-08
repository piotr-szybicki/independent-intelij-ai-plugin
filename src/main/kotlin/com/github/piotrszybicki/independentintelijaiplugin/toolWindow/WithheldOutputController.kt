package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.TokenCounter
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ToolResults
import com.intellij.openapi.project.Project
import java.nio.file.Path
import java.util.Locale

internal class WithheldOutputController(
    private val project: Project,
    private val isBusy: () -> Boolean,
    private val messages: () -> MutableList<ChatMessage>,
    private val setTurnContinuable: (Boolean) -> Unit,
    private val showError: (String) -> Unit,
    private val onContinueTurn: () -> Unit,
) {
    private val withheldCards = mutableMapOf<String, ChatTranscript.RunningTool>()

    fun track(
        toolUseId: String,
        card: ChatTranscript.RunningTool,
    ) {
        withheldCards[toolUseId] = card
    }

    fun offerApproval(
        toolName: String,
        toolUseId: String,
        output: String,
        tokens: Int,
        limit: Int,
    ) {
        showError(
            "Stopped: $toolName returned ${"%,d".format(Locale.ROOT, tokens)} tokens, over the " +
                "${"%,d".format(Locale.ROOT, limit)}-token limit, so it was not sent to the model.",
        )
        setTurnContinuable(true)

        val card = withheldCards[toolUseId] ?: return
        val file = WithheldOutput.save(project, toolName, output)
        card.offerApproval(
            tokens = tokens,
            limit = limit,
            onApprove = { approveWithheldOutput(toolName, toolUseId, output, file) },
            onEdit = file?.let { path -> { openWithheldOutput(path) } },
        )
    }

    fun settleAll() {
        withheldCards.values.forEach { it.closeApproval("Sent as withheld") }
        withheldCards.clear()
        setTurnContinuable(false)
    }

    fun clear() {
        withheldCards.clear()
    }

    private fun openWithheldOutput(file: Path) {
        if (!WithheldOutput.open(project, file)) {
            showError("$file could not be opened.")
        }
    }

    private fun approveWithheldOutput(
        toolName: String,
        toolUseId: String,
        output: String,
        file: Path?,
    ): Boolean {
        if (isBusy()) {
            showError("A reply is already running, so that output was not sent.")
            return false
        }

        val text = file?.let { WithheldOutput.read(it) }?.takeIf { it.isNotBlank() } ?: output
        if (!ToolResults.replace(messages(), toolUseId, text)) {
            showError("That tool call is no longer in the conversation, so the output was not sent.")
            return false
        }

        withheldCards.remove(toolUseId)

        val approvedTokens = TokenCounter.count(text)
        if (withheldCards.isEmpty()) {
            showError(
                "Approved $toolName's output (${"%,d".format(Locale.ROOT, approvedTokens)} tokens). " +
                    "All required outputs are approved; continuing automatically.",
            )
            onContinueTurn()
        } else {
            val remaining = withheldCards.size
            showError(
                "Approved $toolName's output (${"%,d".format(Locale.ROOT, approvedTokens)} tokens). " +
                    "$remaining approval${if (remaining == 1) "" else "s"} remaining.",
            )
        }
        return true
    }
}
