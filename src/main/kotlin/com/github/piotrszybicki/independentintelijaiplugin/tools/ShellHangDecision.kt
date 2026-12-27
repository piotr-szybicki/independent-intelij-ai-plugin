package com.github.piotrszybicki.independentintelijaiplugin.tools

internal enum class ShellHangDecision {
    WAIT,
    SEND_INPUT,
    KILL,
    ASK_USER,
    ;

    companion object {
        fun fromApiValue(raw: String?): ShellHangDecision? =
            when (raw?.trim()?.lowercase()) {
                "wait" -> WAIT
                "send_input" -> SEND_INPUT
                "kill" -> KILL
                "ask_user" -> ASK_USER
                else -> null
            }
    }
}
