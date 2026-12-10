package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

internal interface LiveConsoleHandle {
    fun appendOutput(text: String)

    fun finish()
}
