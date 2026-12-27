package com.github.piotrszybicki.independentintelijaiplugin.tools

import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal object ShellIdleDetector {
    const val DEFAULT_IDLE_SECONDS = 15L
    const val CPU_EPSILON_NANOS = 10_000_000L // 10 ms

    private val PROMPT_PATTERNS: List<Regex> =
        listOf(
            Regex("""\?\s*$""", RegexOption.IGNORE_CASE),
            Regex(""":\s*$""", RegexOption.IGNORE_CASE),
            Regex("""\[y/n\]""", RegexOption.IGNORE_CASE),
            Regex("""\(y/n\)""", RegexOption.IGNORE_CASE),
            Regex("""\(yes/no\)""", RegexOption.IGNORE_CASE),
            Regex("""password""", RegexOption.IGNORE_CASE),
            Regex("""passphrase""", RegexOption.IGNORE_CASE),
            Regex("""press any key""", RegexOption.IGNORE_CASE),
            Regex("""press enter""", RegexOption.IGNORE_CASE),
            Regex("""continue\?""", RegexOption.IGNORE_CASE),
            Regex("""overwrite\?""", RegexOption.IGNORE_CASE),
        )

    fun treeCpuNanos(pid: Long): Long? {
        val root = ProcessHandle.of(pid).orElse(null) ?: return null
        val samples =
            (sequenceOf(root) + root.descendants().iterator().asSequence())
                .mapNotNull {
                    it
                        .info()
                        .totalCpuDuration()
                        .orElse(null)
                        ?.toNanos()
                }.toList()
        return if (samples.isEmpty()) null else samples.sum()
    }

    fun isPromptLike(tail: String): Boolean {
        if (tail.isEmpty()) return false
        val endsWithNewline = tail.endsWith('\n') || tail.endsWith('\r')
        val lastLine = extractLastNonEmptyLine(tail)
        if (lastLine.isEmpty()) return false
        if (!endsWithNewline) return true
        return PROMPT_PATTERNS.any { it.containsMatchIn(lastLine) }
    }

    fun extractLastNonEmptyLine(tail: String): String =
        tail
            .lineSequence()
            .map { it.trim() }
            .lastOrNull { it.isNotEmpty() }
            .orEmpty()

    @Suppress("LongParameterList")
    fun await(
        awaitStep: (timeout: Long, unit: TimeUnit) -> Boolean,
        sampleCpuNanos: () -> Long?,
        sampleOutputSize: () -> Long,
        sampleOutputTail: () -> String,
        timeoutSeconds: Long,
        detectIdle: Boolean = true,
        idleSeconds: Long = DEFAULT_IDLE_SECONDS,
        cpuEpsilonNanos: Long = CPU_EPSILON_NANOS,
        nowNanos: () -> Long = System::nanoTime,
    ): ShellWaitOutcome {
        val start = nowNanos()
        val deadline = start + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        val tracker =
            if (detectIdle) {
                IdleTracker(
                    initialCpu = sampleCpuNanos(),
                    initialOutputSize = sampleOutputSize(),
                    idleSince = start,
                    idleThresholdNanos = TimeUnit.SECONDS.toNanos(idleSeconds),
                    cpuEpsilonNanos = cpuEpsilonNanos,
                )
            } else {
                null
            }

        while (true) {
            val remainingNanos = deadline - nowNanos()
            if (remainingNanos <= 0L) return ShellWaitOutcome.TIMED_OUT

            val stepNanos = minOf(TimeUnit.SECONDS.toNanos(1L), remainingNanos)
            if (awaitStep(stepNanos, TimeUnit.NANOSECONDS)) return ShellWaitOutcome.COMPLETED

            val now = nowNanos()
            val idleOutcome =
                tracker?.check(
                    now = now,
                    cpu = sampleCpuNanos(),
                    outputSize = sampleOutputSize(),
                    tail = sampleOutputTail,
                )
            if (idleOutcome != null) return idleOutcome
            if (now >= deadline) return ShellWaitOutcome.TIMED_OUT
        }
    }

    private class IdleTracker(
        initialCpu: Long?,
        initialOutputSize: Long,
        private var idleSince: Long,
        private val idleThresholdNanos: Long,
        private val cpuEpsilonNanos: Long,
    ) {
        private var lastCpu: Long? = initialCpu
        private var lastOutputSize: Long = initialOutputSize

        fun check(
            now: Long,
            cpu: Long?,
            outputSize: Long,
            tail: () -> String,
        ): ShellWaitOutcome? {
            val previousCpu = lastCpu
            val cpuChanged = cpu != null && (previousCpu == null || abs(cpu - previousCpu) > cpuEpsilonNanos)
            if (cpuChanged || outputSize != lastOutputSize) {
                lastCpu = cpu
                lastOutputSize = outputSize
                idleSince = now
                return null
            }
            if (cpu != null && previousCpu == null) {
                lastCpu = cpu
            }
            if (now - idleSince < idleThresholdNanos) return null
            return if (isPromptLike(tail())) ShellWaitOutcome.IDLE_PROMPT else ShellWaitOutcome.IDLE_GENERIC
        }
    }
}
