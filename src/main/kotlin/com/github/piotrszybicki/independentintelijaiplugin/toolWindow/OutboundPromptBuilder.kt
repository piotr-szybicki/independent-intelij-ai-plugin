package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition

internal object OutboundPromptBuilder {
    data class ReturnedSummary(
        val agentName: String,
        val displayName: String,
        val content: String?,
    )

    data class SkillBlockInput(
        val name: String,
        val displayPath: String,
    )

    sealed interface Decision {
        data object Empty : Decision

        data class BlockedAgentMention(
            val reason: String,
        ) : Decision

        data class StartDraftHandoff(
            val agent: AgentDefinition,
        ) : Decision

        data class StartDirectAgent(
            val agent: AgentDefinition,
            val instructions: String,
        ) : Decision

        data class ApplySessionOption(
            val option: SessionOption,
        ) : Decision

        data class SendTurn(
            val apiMessage: String,
            val displayMarkdown: String,
            val promptDraft: String,
            val unreadableReturns: List<String>,
        ) : Decision
    }

    fun decide(
        rawInput: String,
        agents: List<AgentDefinition>,
        attachments: List<ChatAttachments.PendingAttachment>,
        skills: List<SkillBlockInput>,
        returns: List<ReturnedSummary>,
    ): Decision {
        val text = rawInput.trim()
        val mention = AgentMention.parse(text, agents.map { it.name })
        if (mention != null) {
            val definition = agents.first { it.name == mention.name }
            return when {
                attachments.isNotEmpty() || skills.isNotEmpty() ->
                    Decision.BlockedAgentMention(
                        "Remove attachments and skill mentions before starting an agent this way.",
                    )
                mention.instructions.isEmpty() -> Decision.StartDraftHandoff(definition)
                else -> Decision.StartDirectAgent(definition, mention.instructions)
            }
        }
        SessionOption.fromCommand(text)?.let { return Decision.ApplySessionOption(it) }

        val unreadable = mutableListOf<String>()
        val returnBlocks =
            returns.mapNotNull { returned ->
                val body = returned.content?.takeIf { it.isNotBlank() }
                if (body == null) {
                    unreadable += returned.displayName
                    null
                } else {
                    PrependedBlock(
                        marker = "[Summary from @${returned.agentName} — ${returned.displayName}]",
                        body = "A summary returned by @${returned.agentName}, from the chat that ran it:\n\n$body",
                    )
                }
            }
        val skillBlocks = skills.map(::skillBlock)
        val attachmentBlocks =
            attachments.map { PrependedBlock(AttachmentFileLink.markdown(it.filePath, it.summary), it.body) }
        val prepended = returnBlocks + skillBlocks + attachmentBlocks
        if (text.isEmpty() && prepended.isEmpty()) {
            return if (unreadable.isEmpty()) {
                Decision.Empty
            } else {
                Decision.SendTurn("", "", "", unreadable)
            }
        }

        val attached = prepended.joinToString("\n\n") { it.body }
        val apiMessage =
            when {
                prepended.isEmpty() -> text
                text.isEmpty() -> attached
                else -> "$attached\n\n$text"
            }
        val markers =
            if (prepended.size == 1) {
                prepended.first().marker
            } else {
                prepended.joinToString("\n") { "- ${it.marker}" }
            }
        val displayMarkdown =
            when {
                prepended.isEmpty() -> text
                text.isEmpty() -> markers
                else -> "$markers\n\n$text"
            }
        return Decision.SendTurn(
            apiMessage = apiMessage,
            displayMarkdown = displayMarkdown,
            promptDraft = text,
            unreadableReturns = unreadable,
        )
    }

    private fun skillBlock(skill: SkillBlockInput): PrependedBlock =
        PrependedBlock(
            marker = "🧭 `/${skill.name}`",
            body =
                "The user invoked the skill \"${skill.name}\" for this message by typing " +
                    "/${skill.name}. Its instructions are in `${skill.displayPath}`: read that file first and " +
                    "follow it for this request, rather than working from the description of it " +
                    "you were given. If it turns out not to fit what is being asked, say so " +
                    "instead of quietly ignoring it.",
        )

    private data class PrependedBlock(
        val marker: String,
        val body: String,
    )
}
