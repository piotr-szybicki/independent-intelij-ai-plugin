package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentHandoff
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalDecision
import com.github.piotrszybicki.independentintelijaiplugin.aicodingagent.ApprovalRequest

internal interface TranscriptInteractiveCards {
    interface QuestionHandle {
        fun cancel()
    }

    interface ApprovalHandle {
        fun settle(statusText: String)
    }

    interface HandoffCallbacks {
        fun onOpenSpec(handoff: AgentHandoff)

        fun onProceed(
            current: AgentHandoff,
            settle: (AgentHandoff) -> Unit,
        ): Boolean

        fun onCancel(
            current: AgentHandoff,
            settle: (AgentHandoff) -> Unit,
        )

        fun onOpenChildChat(childChatId: String)
    }

    fun presentQuestion(
        question: String,
        answers: List<String>,
        onAnswered: (String) -> Unit,
    ): QuestionHandle

    fun presentApproval(
        request: ApprovalRequest,
        onDecision: (ApprovalDecision) -> Unit,
    ): ApprovalHandle

    fun addHandoff(
        agentName: String,
        description: String,
        displayPath: String,
        handoff: AgentHandoff,
    )
}
