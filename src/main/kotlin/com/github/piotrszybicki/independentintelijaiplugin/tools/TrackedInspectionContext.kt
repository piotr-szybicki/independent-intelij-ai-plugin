package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.codeInspection.CommonProblemDescriptor
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemDescriptorUtil
import com.intellij.codeInspection.ex.GlobalInspectionContextEx

internal fun GlobalInspectionContextEx.findings(): String {
    val results = linkedSetOf<String>()
    var omitted = 0
    var size = 0
    for (wrapper in usedTools.flatMap { it.tools }.map { it.tool }) {
        for (descriptor in getPresentation(wrapper).problemDescriptors) {
            val finding = formatFinding(wrapper.displayName, descriptor)
            if (finding in results) continue
            if (results.size >= MAX_FINDINGS || size + finding.length > MAX_OUTPUT_CHARS) {
                omitted++
            } else {
                results.add(finding)
                size += finding.length
            }
        }
    }
    if (results.isEmpty()) return "Code inspection completed. No findings were reported."
    return buildString {
        append("Code inspection completed. Findings:\n\n")
        append(results.joinToString("\n"))
        if (omitted > 0) append("\n\n$omitted additional finding(s) omitted.")
    }
}

private fun formatFinding(
    displayName: String,
    descriptor: CommonProblemDescriptor,
): String {
    val problem = descriptor as? ProblemDescriptor
    val element = problem?.psiElement
    val path = element?.containingFile?.virtualFile?.path
    val line = problem?.lineNumber?.takeIf { it >= 0 }?.plus(1)
    val location = path?.let { if (line != null) "$it:$line: " else "$it: " }.orEmpty()
    val message = ProblemDescriptorUtil.renderDescriptionMessage(descriptor, element)
    return "$location$displayName: $message".take(MAX_FINDING_CHARS)
}

private const val MAX_FINDINGS = 100
private const val MAX_OUTPUT_CHARS = 24_000
private const val MAX_FINDING_CHARS = 4_000
