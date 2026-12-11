package com.github.piotrszybicki.independentintelijaiplugin.history

internal data class ChatHistoryEntry(
    val chat: ChatSummary,
    val depth: Int,
    val isLastChild: Boolean = true,
    val ancestorContinues: List<Boolean> = emptyList(),
    val directChildCount: Int = 0,
) {
    val isSubConversation: Boolean
        get() = depth > 0 || chat.parentChatId != null
}
