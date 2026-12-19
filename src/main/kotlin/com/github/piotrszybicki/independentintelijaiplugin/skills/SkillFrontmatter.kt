package com.github.piotrszybicki.independentintelijaiplugin.skills

object SkillFrontmatter {
    private const val FENCE = "---"

    fun parse(text: String): Map<String, String> {
        val lines = text.lines().map { it.trimEnd('\r') }
        val open = openingFence(lines) ?: return emptyMap()
        val close = closingFence(lines, open + 1) ?: return emptyMap()

        val fields = mutableMapOf<String, String>()
        var i = open + 1
        while (i < close) {
            i = parseEntry(lines, i, close, fields)
        }
        return fields
    }

    fun stripFrontmatter(text: String): String {
        val lines = text.lines().map { it.trimEnd('\r') }
        val open = openingFence(lines) ?: return text
        val close = closingFence(lines, open + 1) ?: return text
        return lines.drop(close + 1).joinToString("\n")
    }

    private fun parseEntry(
        lines: List<String>,
        start: Int,
        close: Int,
        fields: MutableMap<String, String>,
    ): Int {
        val line = lines[start]
        if (isSkippable(line)) return start + 1
        val colon = line.indexOf(':')
        if (colon <= 0) return start + 1

        val key = line.substring(0, colon).trim()
        val rest = line.substring(colon + 1).trim()
        if (!rest.startsWith("|") && !rest.startsWith(">")) {
            fields[key] = unquote(rest)
            return start + 1
        }
        return parseBlockScalar(lines, start + 1, close, rest.startsWith(">"), key, fields)
    }

    private fun parseBlockScalar(
        lines: List<String>,
        from: Int,
        close: Int,
        folded: Boolean,
        key: String,
        fields: MutableMap<String, String>,
    ): Int {
        val body = mutableListOf<String>()
        var i = from
        while (i < close && (lines[i].isBlank() || lines[i].startsWith(" ") || lines[i].startsWith("\t"))) {
            body.add(lines[i].trim())
            i++
        }
        fields[key] =
            if (folded) {
                body.filter { it.isNotEmpty() }.joinToString(" ")
            } else {
                body.joinToString("\n").trim()
            }
        return i
    }

    private fun isSkippable(line: String): Boolean =
        line.isBlank() || line.startsWith(" ") || line.startsWith("\t") || line.trimStart().startsWith("#")

    private fun openingFence(lines: List<String>): Int? {
        val first = lines.indexOfFirst { it.isNotBlank() }
        if (first < 0 || lines[first].trim() != FENCE) return null
        return first
    }

    private fun closingFence(
        lines: List<String>,
        from: Int,
    ): Int? {
        for (i in from until lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed == FENCE || trimmed == "...") return i
        }
        return null
    }

    private fun unquote(value: String): String {
        if (value.length >= 2) {
            val first = value.first()
            if ((first == '"' || first == '\'') && value.last() == first) {
                return value.substring(1, value.length - 1)
            }
        }
        return value.substringBefore(" #").trim()
    }
}
