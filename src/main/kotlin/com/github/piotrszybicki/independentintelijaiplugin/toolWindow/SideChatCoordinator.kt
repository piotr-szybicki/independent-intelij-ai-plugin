package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools

internal class SideChatCoordinator(
    private val isBusy: () -> Boolean,
    private val currentSession: () -> ConversationSession,
    private val isTranscriptEmpty: () -> Boolean,
    private val providerBar: ProviderBar,
    private val composer: ChatComposerPanel,
    private val host: Host,
) {
    interface Host {
        fun saveCurrentChat(
            active: Boolean,
            background: Boolean,
        )

        fun resetToNewSession(
            parentChatId: String?,
            toolsOverride: ConversationTools? = null,
            providerSelection: Pair<String?, String?>? = null,
        )
    }

    fun startCodeSideChat(
        code: String,
        displayPath: String,
        filePath: String?,
        extension: String,
        lineRange: String,
        subChat: Boolean,
    ) {
        if (!checkSelectionFits(code)) return
        if (isBusy()) {
            composer.footer.statusText = "Wait for the current reply to finish before switching chats."
            return
        }
        val current = currentSession()
        if (subChat && (isTranscriptEmpty() || current.messages.isEmpty())) {
            composer.footer.statusText = "Start a conversation before opening a sub-chat."
            return
        }
        val parentId = current.id.takeIf { subChat }
        val providerSelection = (providerBar.configurationName to providerBar.modelName).takeIf { subChat }
        val tools = current.conversationTools.takeIf { subChat }
        host.saveCurrentChat(active = false, background = false)
        host.resetToNewSession(
            parentChatId = parentId,
            toolsOverride = tools,
            providerSelection = providerSelection,
        )
        composer.draftText = ""
        composer.attachments.startSideChat(code, displayPath, filePath, extension, lineRange)
        composer.focusInput()
    }

    fun startTextSideChat(text: String) {
        if (!checkSelectionFits(text)) return
        if (isBusy()) {
            composer.footer.statusText = "Wait for the current reply to finish before starting a side chat."
            return
        }
        val current = currentSession()
        val parent = current.id.takeIf { !isTranscriptEmpty() && current.messages.isNotEmpty() }
        host.saveCurrentChat(active = false, background = false)
        host.resetToNewSession(parentChatId = parent)
        composer.footer.clearStatus()
        composer.draftText = ""
        composer.attachments.add(
            body = "Selected text from the parent conversation:\n\n$text",
            summary = "Selected chat text",
            filePath = null,
        )
        composer.focusInput()
    }

    private fun checkSelectionFits(text: String): Boolean {
        if (fitsSelection(text)) return true
        composer.footer.statusText = "The selection is too large to attach. Select a smaller portion."
        return false
    }

    companion object {
        const val MAX_SIDE_CHAT_CHARS = 140_000

        fun fitsSelection(text: String): Boolean = text.length <= MAX_SIDE_CHAT_CHARS
    }
}
