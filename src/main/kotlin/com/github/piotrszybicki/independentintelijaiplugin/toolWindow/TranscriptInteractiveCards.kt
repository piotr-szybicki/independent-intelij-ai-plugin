package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import com.github.piotrszybicki.independentintelijaiplugin.agents.AgentHandoff

internal interface TranscriptInteractiveCards {
    interface QuestionHandle {
        fun cancel()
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

    fun addHandoff(
        agentName: String,
        description: String,
        displayPath: String,
        handoff: AgentHandoff,
    )
}
