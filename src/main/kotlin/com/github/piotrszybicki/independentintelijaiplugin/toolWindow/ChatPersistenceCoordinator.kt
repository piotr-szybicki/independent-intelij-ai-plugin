package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatTitleSummarizer
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredChat
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.util.concurrent.ConcurrentHashMap

internal class ChatPersistenceCoordinator(
    private val project: Project,
    private val chatHistory: () -> ChatHistoryService,
    private val titleSummarizer: () -> ChatTitleSummarizer,
    private val onTitleSummarized: (chatId: String, title: String) -> Unit,
) {
    private val autoTitleAttempted = ConcurrentHashMap.newKeySet<String>()

    fun clearAutoTitleAttempt(chatId: String) {
        autoTitleAttempted.remove(chatId)
    }

    fun save(
        chat: StoredChat?,
        leavingId: String,
        fallbackConfiguration: String,
        active: Boolean,
        background: Boolean = true,
    ) {
        val write =
            Runnable {
                when {
                    chat != null -> {
                        chatHistory().save(chat, active)
                        if (background) maybeSummarizeTitle(chat, fallbackConfiguration)
                    }
                    !active && chatHistory().activeId() == leavingId -> chatHistory().setActiveId(null)
                }
            }
        if (background) ApplicationManager.getApplication().executeOnPooledThread(write) else write.run()
    }

    private fun maybeSummarizeTitle(
        chat: StoredChat,
        fallbackConfiguration: String,
    ) {
        if (chat.titleSummarized) return
        val hasUser = chat.transcript.any { it.kind == StoredRow.USER && it.text.isNotBlank() }
        val hasAssistant = chat.transcript.any { it.kind == StoredRow.ASSISTANT && it.text.isNotBlank() }
        if (!hasUser || !hasAssistant) return
        if (!autoTitleAttempted.add(chat.id)) return

        titleSummarizer()
            .summarize(chat, fallbackConfiguration)
            .onSuccess { summarized ->
                if (chatHistory().updateTitle(chat.id, summarized, summarized = true)) {
                    ApplicationManager.getApplication().invokeLater({
                        onTitleSummarized(chat.id, summarized)
                    }, project.disposed)
                }
            }
    }
}
