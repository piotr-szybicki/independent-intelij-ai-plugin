package com.github.piotrszybicki.independentintelijaiplugin.tools

internal data class ShellHangContext(
    val command: String,
    val shellDialect: String,
    val idleSeconds: Long,
    val outputTail: String,
)
