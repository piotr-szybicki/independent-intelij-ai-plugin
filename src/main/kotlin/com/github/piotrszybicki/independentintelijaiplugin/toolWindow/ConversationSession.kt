package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentDefinition
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentReturn
import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentSession
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ChatMessage
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ContextMeter
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.SessionUsage
import com.github.piotrszybicki.independentintelijaiplugin.history.ChatHistoryService
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredChat
import com.github.piotrszybicki.independentintelijaiplugin.history.StoredRow
import com.github.piotrszybicki.independentintelijaiplugin.settings.ConversationTools
import com.github.piotrszybicki.independentintelijaiplugin.skills.SkillDefinition

internal class ConversationSession private constructor(
    val id: String,
    val createdAt: Long,
    var parentChatId: String?,
    val messages: MutableList<ChatMessage>,
    var agentSession: AgentSession?,
    var activeAgent: AgentDefinition?,
    var conversationTools: ConversationTools,
    var usage: SessionUsage,
    var summarizedTitle: String? = null,
) {
    val contextMeter = ContextMeter()
    val promptHistory = PromptHistory()
    val approvalState = ChatApprovalState()
    var raisedMaxTokens: Int = 0
    private val invokedSkillList = mutableListOf<SkillDefinition>()

    val pendingInvokedSkills: List<SkillDefinition>
        get() = invokedSkillList.toList()

    val effectiveParentChatId: String?
        get() = parentChatId ?: agentSession?.parentChatId

    val hasSummarizedTitle: Boolean
        get() = !summarizedTitle.isNullOrBlank()

    fun rollbackMessagesTo(size: Int): List<ChatMessage> {
        if (messages.size <= size) return emptyList()
        val dropped = messages.drop(size)
        while (messages.size > size) {
            messages.removeAt(messages.lastIndex)
        }
        return dropped
    }

    fun addInvokedSkill(skill: SkillDefinition) {
        conversationTools = conversationTools.withSkill(skill.name)
        if (invokedSkillList.none { it.name == skill.name }) {
            invokedSkillList += skill
        }
    }

    fun clearInvokedSkills(onlyName: String? = null) {
        if (onlyName == null) {
            invokedSkillList.clear()
        } else {
            invokedSkillList.removeAll { it.name == onlyName }
        }
    }

    fun toStoredChat(
        rows: List<StoredRow>,
        configurationName: String?,
        modelName: String?,
        returns: List<AgentReturn>,
    ): StoredChat? {
        if (rows.isEmpty()) return null
        val title = summarizedTitle?.takeIf { it.isNotBlank() } ?: ChatHistoryService.titleFor(rows)
        return StoredChat(
            id = id,
            title = title,
            createdAt = createdAt,
            updatedAt = System.currentTimeMillis(),
            messages = messages.toList(),
            transcript = rows,
            usage = usage,
            context = contextMeter.snapshot(),
            configurationName = configurationName,
            model = modelName,
            agent = agentSession,
            returns = returns,
            conversationTools = conversationTools.takeIf { it.isCustom },
            promptHistory = promptHistory.snapshot,
            parentChatId = parentChatId,
            titleSummarized = hasSummarizedTitle,
        )
    }

    companion object {
        fun fresh(
            defaultTools: ConversationTools,
            id: String = ChatHistoryService.newChatId(),
            createdAt: Long = System.currentTimeMillis(),
            parentChatId: String? = null,
        ): ConversationSession =
            ConversationSession(
                id = id,
                createdAt = createdAt,
                parentChatId = parentChatId,
                messages = mutableListOf(),
                agentSession = null,
                activeAgent = null,
                conversationTools = defaultTools,
                usage = SessionUsage(),
            )

        fun fromStored(
            chat: StoredChat,
            defaultTools: ConversationTools,
            resolveAgent: (AgentSession) -> AgentDefinition,
        ): ConversationSession =
            ConversationSession(
                id = chat.id,
                createdAt = chat.createdAt,
                parentChatId = chat.parentChatId,
                messages = chat.messages.toMutableList(),
                agentSession = chat.agent,
                activeAgent = chat.agent?.let(resolveAgent),
                conversationTools = chat.conversationTools ?: defaultTools,
                usage = chat.usage ?: SessionUsage(),
                summarizedTitle = chat.title.takeIf { chat.titleSummarized && it.isNotBlank() },
            ).apply {
                contextMeter.restore(chat.context)
                promptHistory.restore(chat.promptHistory)
            }
    }
}
