package com.github.piotrszybicki.independentintelijaiplugin.settings

data class FindInFilesConfig(
    val blockedPhrases: List<String>,
) {
    fun blocking(query: String): String? {
        val normalised = query.trim()
        if (normalised.isEmpty()) return null
        return blockedPhrases.firstOrNull { it.equals(normalised, ignoreCase = true) }
    }

    companion object {
        val DEFAULT = FindInFilesConfig(blockedPhrases = emptyList())
    }
}
