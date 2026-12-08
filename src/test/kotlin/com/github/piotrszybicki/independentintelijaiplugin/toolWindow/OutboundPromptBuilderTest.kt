package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundPromptBuilderTest {
    private val reviewer =
        AgentDefinition(
            name = "reviewer",
            description = "Reviews code",
            prompt = "Review carefully.",
            origin = AgentDefinition.FILE,
        )

    @Test
    fun `routes bare and instructed agent mentions and blocks when attachments are pending`() {
        val draft =
            OutboundPromptBuilder.decide(
                rawInput = "  @reviewer  ",
                agents = listOf(reviewer),
                attachments = emptyList(),
                skills = emptyList(),
                returns = emptyList(),
            )
        assertEquals(OutboundPromptBuilder.Decision.StartDraftHandoff(reviewer), draft)

        val direct =
            OutboundPromptBuilder.decide(
                rawInput = "@reviewer check ChatPanel.kt",
                agents = listOf(reviewer),
                attachments = emptyList(),
                skills = emptyList(),
                returns = emptyList(),
            )
        assertEquals(
            OutboundPromptBuilder.Decision.StartDirectAgent(reviewer, "check ChatPanel.kt"),
            direct,
        )

        val blocked =
            OutboundPromptBuilder.decide(
                rawInput = "@reviewer",
                agents = listOf(reviewer),
                attachments = listOf(ChatAttachments.PendingAttachment("Foo.kt", "class Foo")),
                skills = emptyList(),
                returns = emptyList(),
            )
        assertTrue(blocked is OutboundPromptBuilder.Decision.BlockedAgentMention)
    }

    @Test
    fun `recognizes session option slash commands and blank input`() {
        val empty =
            OutboundPromptBuilder.decide(
                rawInput = "   ",
                agents = listOf(reviewer),
                attachments = emptyList(),
                skills = emptyList(),
                returns = emptyList(),
            )
        assertEquals(OutboundPromptBuilder.Decision.Empty, empty)

        val option = SessionOption.CODING_TOOLS
        val parsed =
            OutboundPromptBuilder.decide(
                rawInput = "+${option.command}",
                agents = listOf(reviewer),
                attachments = emptyList(),
                skills = emptyList(),
                returns = emptyList(),
            )
        assertEquals(OutboundPromptBuilder.Decision.ApplySessionOption(option), parsed)
    }

    @Test
    fun `prepends returned summaries, skills, and attachments in order while reporting unreadable returns`() {
        val decision =
            OutboundPromptBuilder.decide(
                rawInput = "Please apply the suggestions.",
                agents = listOf(reviewer),
                attachments = listOf(ChatAttachments.PendingAttachment("Snippet", "val x = 1")),
                skills = listOf(OutboundPromptBuilder.SkillBlockInput("refactor", ".agents/skills/refactor/SKILL.md")),
                returns =
                    listOf(
                        OutboundPromptBuilder.ReturnedSummary("reviewer", "review-1.md", "Looks solid."),
                        OutboundPromptBuilder.ReturnedSummary("tester", "missing.md", null),
                    ),
            ) as OutboundPromptBuilder.Decision.SendTurn

        assertEquals(listOf("missing.md"), decision.unreadableReturns)
        assertEquals("Please apply the suggestions.", decision.promptDraft)
        val summaryPos = decision.apiMessage.indexOf("A summary returned by @reviewer")
        val skillPos = decision.apiMessage.indexOf("/refactor")
        assertTrue(summaryPos < skillPos)
        assertTrue(skillPos < decision.apiMessage.indexOf("val x = 1"))
        assertTrue(decision.apiMessage.endsWith("\n\nPlease apply the suggestions."))
        assertTrue(decision.displayMarkdown.contains("- [Summary from @reviewer — review-1.md]"))
        assertTrue(decision.displayMarkdown.contains("- 🧭 `/refactor`"))
        assertTrue(decision.displayMarkdown.contains("- 📎 `Snippet`"))
    }
}
