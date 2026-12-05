package com.github.piotrszybicki.independentintelijaiplugin.history

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Test

class StoredChatParentTest {
    private val gson = Gson()

    @Test
    fun `ordinary sub-chat parent survives serialization`() {
        val restored = gson.fromJson(gson.toJson(chat(parentChatId = "parent")), StoredChat::class.java)

        assertEquals("parent", restored.historyParentId)
    }

    @Test
    fun `older agent chats retain their parent`() {
        val oldChat = chat(agent = AgentSession("agent", "parent", null))
        val restored = gson.fromJson(gson.toJson(oldChat), StoredChat::class.java)

        assertEquals("parent", restored.historyParentId)
    }

    private fun chat(
        parentChatId: String? = null,
        agent: AgentSession? = null,
    ) = StoredChat(
        id = "child",
        title = "Child",
        createdAt = 1,
        updatedAt = 1,
        messages = emptyList(),
        transcript = emptyList(),
        agent = agent,
        parentChatId = parentChatId,
    )
}
