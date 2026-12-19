package com.github.piotrszybicki.independentintelijaiplugin.changes

internal object ChangeHunkOperations {
    fun mergeAccepted(
        baseline: String,
        current: String,
        hunk: Hunk,
    ): String? {
        val baselineLines = baseline.split("\n")
        val currentLines = current.split("\n")
        if (!hunk.fits(baselineLines.size, currentLines.size)) return null
        return buildList {
            addAll(baselineLines.subList(0, hunk.oldStart))
            addAll(currentLines.subList(hunk.newStart, hunk.newEnd))
            addAll(baselineLines.subList(hunk.oldEnd, baselineLines.size))
        }.joinToString("\n")
    }

    fun restoreRejected(
        baseline: String,
        current: String,
        hunk: Hunk,
    ): String? {
        val baselineLines = baseline.split("\n")
        val currentLines = current.split("\n")
        if (!hunk.fits(baselineLines.size, currentLines.size)) return null
        return buildList {
            addAll(currentLines.subList(0, hunk.newStart))
            addAll(baselineLines.subList(hunk.oldStart, hunk.oldEnd))
            addAll(currentLines.subList(hunk.newEnd, currentLines.size))
        }.joinToString("\n")
    }

    private fun Hunk.fits(
        baselineLineCount: Int,
        currentLineCount: Int,
    ): Boolean =
        oldStart in 0..oldEnd &&
            oldEnd <= baselineLineCount &&
            newStart in 0..newEnd &&
            newEnd <= currentLineCount
}
