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
        decideAgentMention(text, agents, attachments, skills)?.let { return it }
        SessionOption.fromCommand(text)?.let { return Decision.ApplySessionOption(it) }

        val (returnBlocks, unreadable) = collectReturnBlocks(returns)
        val skillBlocks = skills.map(::skillBlock)
        val attachmentBlocks =
            attachments.map { PrependedBlock(AttachmentFileLink.markdown(it.filePath, it.summary), it.body) }
        val prepended = returnBlocks + skillBlocks + attachmentBlocks
        if (text.isEmpty() && prepended.isEmpty()) {
            return if (unreadable.isEmpty()) Decision.Empty else Decision.SendTurn("", "", "", unreadable)
        }
        return buildSendTurn(text, prepended, unreadable)
    }

    private fun decideAgentMention(
        text: String,
        agents: List<AgentDefinition>,
        attachments: List<ChatAttachments.PendingAttachment>,
        skills: List<SkillBlockInput>,
    ): Decision? {
        val mention = AgentMention.parse(text, agents.map { it.name }) ?: return null
        val definition = agents.first { it.name == mention.name }
        return when {
            attachments.isNotEmpty() || skills.isNotEmpty() ->
                Decision.BlockedAgentMention("Remove attachments and skill mentions before starting an agent this way.")
            mention.instructions.isEmpty() -> Decision.StartDraftHandoff(definition)
            else -> Decision.StartDirectAgent(definition, mention.instructions)
        }
    }

    private fun collectReturnBlocks(returns: List<ReturnedSummary>): Pair<List<PrependedBlock>, List<String>> {
        val unreadable = mutableListOf<String>()
        val blocks =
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
        return blocks to unreadable
    }

    private fun buildSendTurn(
        text: String,
        prepended: List<PrependedBlock>,
        unreadable: List<String>,
    ): Decision.SendTurn {
        val attached = prepended.joinToString("\n\n") { it.body }
        val markers =
            if (prepended.size == 1) {
                prepended.first().marker
            } else {
                prepended.joinToString("\n") { "- ${it.marker}" }
            }
        return Decision.SendTurn(
            apiMessage = combine(attached, text, prepended.isEmpty()),
            displayMarkdown = combine(markers, text, prepended.isEmpty()),
            promptDraft = text,
            unreadableReturns = unreadable,
        )
    }

    private fun combine(
        prefix: String,
        text: String,
        noPrefix: Boolean,
    ): String =
        when {
            noPrefix -> text
            text.isEmpty() -> prefix
            else -> "$prefix\n\n$text"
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
