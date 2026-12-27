package com.github.piotrszybicki.independentintelijaiplugin.tools

internal fun interface ShellHangClassifier {
    fun classify(context: ShellHangContext): ShellHangClassification?
}
