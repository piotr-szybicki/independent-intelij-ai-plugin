package com.github.piotrszybicki.independentintelijaiplugin.history

internal object ChatHistoryHierarchy {
    fun levelOf(
        chatId: String,
        chats: List<ChatSummary>,
    ): Int? {
        val byId = chats.associateBy(ChatSummary::id)
        var current = byId[chatId] ?: return null
        val visited = mutableSetOf<String>()
        var level = 1

        while (true) {
            if (!visited.add(current.id)) return null
            val parentId = current.parentChatId ?: return level
            current = byId[parentId] ?: return null
            level++
        }
    }

    fun arrange(chats: List<ChatSummary>): List<ChatHistoryEntry> {
        val byId = chats.associateBy(ChatSummary::id)
        val children =
            chats
                .filter { chat -> chat.parentChatId?.let { it != chat.id && byId.containsKey(it) } == true }
                .groupBy { it.parentChatId }
        val activity = mutableMapOf<String, Long>()

        fun latestActivity(
            chat: ChatSummary,
            ancestors: Set<String> = emptySet(),
        ): Long {
            activity[chat.id]?.let { return it }
            if (chat.id in ancestors) return chat.updatedAt
            val latest =
                children[chat.id]
                    .orEmpty()
                    .maxOfOrNull { latestActivity(it, ancestors + chat.id) }
                    ?.coerceAtLeast(chat.updatedAt)
                    ?: chat.updatedAt
            activity[chat.id] = latest
            return latest
        }

        val result = mutableListOf<ChatHistoryEntry>()
        val visited = mutableSetOf<String>()

        fun append(
            chat: ChatSummary,
            depth: Int,
            isLastChild: Boolean,
            ancestorContinues: List<Boolean>,
        ) {
            if (!visited.add(chat.id)) return
            val orderedChildren =
                children[chat.id]
                    .orEmpty()
                    .filterNot { it.id in visited }
                    .sortedByDescending { latestActivity(it) }
            result +=
                ChatHistoryEntry(
                    chat = chat,
                    depth = depth,
                    isLastChild = isLastChild,
                    ancestorContinues = ancestorContinues,
                    directChildCount = orderedChildren.size,
                )
            val nextAncestorContinues =
                if (depth == 0) {
                    emptyList()
                } else {
                    ancestorContinues + !isLastChild
                }
            orderedChildren.forEachIndexed { index, child ->
                append(
                    chat = child,
                    depth = depth + 1,
                    isLastChild = index == orderedChildren.lastIndex,
                    ancestorContinues = nextAncestorContinues,
                )
            }
        }

        chats
            .filter { it.parentChatId == null || it.parentChatId !in byId || it.parentChatId == it.id }
            .sortedByDescending { latestActivity(it) }
            .forEach { append(it, depth = 0, isLastChild = true, ancestorContinues = emptyList()) }

        chats
            .filterNot { it.id in visited }
            .sortedByDescending { latestActivity(it) }
            .forEach { append(it, depth = 0, isLastChild = true, ancestorContinues = emptyList()) }

        return result
    }
}
