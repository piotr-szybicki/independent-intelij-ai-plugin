package com.github.piotrszybicki.independentintelijaiplugin.tools

object ToolNames {
    private val RENAMED =
        mapOf(
            "web_serch" to "web_search",
            "get_class_sturcture" to "get_class_structure",
        )

    fun current(name: String): String = RENAMED[name] ?: name
}
