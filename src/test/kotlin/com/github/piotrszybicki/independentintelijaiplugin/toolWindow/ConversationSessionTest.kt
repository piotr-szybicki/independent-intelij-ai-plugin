package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ConversationSessionTest {
    @Test
    fun `rolls back message history and returns dropped tail`() {
        val session = ConversationSession.fresh(ConversationTools.INHERIT, id = "chat-1")
        session.messages += ChatMessage.text("user", "first")
        session.messages += ChatMessage.text("assistant", "reply")
        session.messages += ChatMessage.text("user", "second")

        val dropped = session.rollbackMessagesTo(2)

        assertEquals(1, dropped.size)
        assertEquals(2, session.messages.size)
    }

    @Test
    fun `tracks invoked skills and removes individual or all pending skills`() {
        val session = ConversationSession.fresh(ConversationTools.INHERIT, id = "chat-1")
        val tdd = SkillDefinition("tdd", "Test first", File("tdd/SKILL.md"))
        val clean = SkillDefinition("clean", "Clean code", File("clean/SKILL.md"))

        session.addInvokedSkill(tdd)
        session.addInvokedSkill(tdd)
        session.addInvokedSkill(clean)
        assertEquals(listOf("tdd", "clean"), session.pendingInvokedSkills.map { it.name })
        assertEquals(setOf("tdd", "clean"), session.conversationTools.activeSkills)

        session.clearInvokedSkills("tdd")
        assertEquals(listOf("clean"), session.pendingInvokedSkills.map { it.name })

        session.clearInvokedSkills()
        assertEquals(emptyList<SkillDefinition>(), session.pendingInvokedSkills)
    }

    @Test
    fun `round-trips stored chat and resolves effective parent id`() {
        val session = ConversationSession.fresh(ConversationTools.INHERIT, id = "child-1", createdAt = 42L)
        assertNull(session.toStoredChat(emptyList(), "openai", "gpt-5", emptyList()))

        session.messages += ChatMessage.text("user", "Hello")
        session.agentSession = AgentSession("reviewer", "parent-99", "spec.md")
        session.promptHistory.record("Hello")
        val stored =
            session.toStoredChat(
                rows = listOf(StoredRow(StoredRow.USER, text = "Hello")),
                configurationName = "openai",
                modelName = "gpt-5",
                returns = emptyList(),
            )!!

        val restored =
            ConversationSession.fromStored(stored, ConversationTools.INHERIT) { agent ->
                AgentDefinition(agent.agentName, "desc", "prompt", origin = AgentDefinition.FILE)
            }

        assertEquals("child-1", restored.id)
        assertEquals("parent-99", restored.effectiveParentChatId)
        assertEquals("reviewer", restored.activeAgent?.name)
        assertEquals(1, restored.messages.size)
        assertNull(restored.summarizedTitle)
    }

    @Test
    fun `preserves summarized title across save and restore`() {
        val session = ConversationSession.fresh(ConversationTools.INHERIT, id = "chat-2", createdAt = 100L)
        session.messages += ChatMessage.text("user", "Long raw prompt text that makes a poor title")
        session.summarizedTitle = "Improve history panel layout"

        val stored =
            session.toStoredChat(
                rows = listOf(StoredRow(StoredRow.USER, text = "Long raw prompt text that makes a poor title")),
                configurationName = "openai",
                modelName = "gpt-5",
                returns = emptyList(),
            )!!

        assertEquals("Improve history panel layout", stored.title)
        assertEquals(true, stored.titleSummarized)

        val restored =
            ConversationSession.fromStored(stored, ConversationTools.INHERIT) { agent ->
                AgentDefinition(agent.agentName, "desc", "prompt", origin = AgentDefinition.FILE)
            }

        assertEquals("Improve history panel layout", restored.summarizedTitle)
        assertEquals(true, restored.hasSummarizedTitle)
    }
}
