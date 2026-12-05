package com.github.piotrszybicki.independentintelijaiplugin.history

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SideChatHistoryTest {
    private val gson = Gson()

    @Test
    fun `side chat parent survives serialization and index rebuilding`() {
        val parent = chat("parent")
        val child = chat("child", parentChatId = "parent")
        val restored = gson.fromJson(gson.toJson(child), StoredChat::class.java)

        assertEquals("parent", restored.parentChatId)
        assertNull(restored.toSummary().agentName)
        val entries = ChatHistoryHierarchy.arrange(listOf(restored.toSummary(), parent.toSummary()))
        assertEquals(listOf("parent", "child"), entries.map { it.chat.id })
        assertEquals(listOf(0, 1), entries.map { it.depth })
    }

    @Test
    fun `older agent chats still use their agent parent`() {
        val original = chat("agent").copy(agent = AgentSession("helper", "parent", null))
        val restored = gson.fromJson(gson.toJson(original), StoredChat::class.java)

        assertNull(restored.parentChatId)
        assertEquals("parent", restored.toSummary().parentChatId)
        assertEquals("helper", restored.toSummary().agentName)
    }

    private fun chat(
        id: String,
        parentChatId: String? = null,
    ) = StoredChat(
        id = id,
        title = id,
        createdAt = 1,
        updatedAt = 1,
        messages = listOf(ChatMessage.text("user", "Hello")),
        transcript = listOf(StoredRow(StoredRow.USER, "Hello")),
        parentChatId = parentChatId,
    )
}
