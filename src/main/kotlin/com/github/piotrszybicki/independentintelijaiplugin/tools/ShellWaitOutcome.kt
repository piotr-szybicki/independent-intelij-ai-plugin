package com.github.piotrszybicki.independentintelijaiplugin.tools

internal enum class ShellWaitOutcome {
    COMPLETED,
    TIMED_OUT,
    IDLE_PROMPT,
    IDLE_GENERIC,
}
