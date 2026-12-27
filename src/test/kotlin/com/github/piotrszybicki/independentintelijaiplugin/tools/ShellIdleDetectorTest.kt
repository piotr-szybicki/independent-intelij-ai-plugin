package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ShellIdleDetectorTest {
    @Test
    fun `isPromptLike detects common interactive prompts`() {
        val prompts =
            listOf(
                "Proceed? [y/N]\n",
                "Continue? (y/n)\n",
                "Are you sure? (yes/no)\n",
                "Enter password:\n",
                "Enter passphrase for key:\n",
                "Press any key to continue\n",
                "Press Enter to exit\n",
                "Overwrite file?\n",
                "Username: ",
                "partial line without newline",
            )
        for (prompt in prompts) {
            assertTrue("Expected prompt-like for: '$prompt'", ShellIdleDetector.isPromptLike(prompt))
        }
    }

    @Test
    fun `isPromptLike rejects normal completed lines and empty output`() {
        val normal =
            listOf(
                "",
                "   \n",
                "BUILD SUCCESSFUL in 5s\n",
                "Downloaded 12 packages.\n",
                "Tests run: 10, Failures: 0\n",
            )
        for (line in normal) {
            assertFalse("Expected non-prompt for: '$line'", ShellIdleDetector.isPromptLike(line))
        }
    }

    @Test
    fun `await returns IDLE_PROMPT when cpu and output are unchanged`() {
        var now = 0L
        val outcome =
            ShellIdleDetector.await(
                awaitStep = { _, _ ->
                    now += TimeUnit.SECONDS.toNanos(1)
                    false
                },
                sampleCpuNanos = { 100_000_000L },
                sampleOutputSize = { 12L },
                sampleOutputTail = { "Proceed? [y/N]\n" },
                timeoutSeconds = 60,
                idleSeconds = 3,
                nowNanos = { now },
            )
        assertEquals(ShellWaitOutcome.IDLE_PROMPT, outcome)
    }

    @Test
    fun `await returns IDLE_GENERIC when idle without prompt`() {
        var now = 0L
        val outcome =
            ShellIdleDetector.await(
                awaitStep = { _, _ ->
                    now += TimeUnit.SECONDS.toNanos(1)
                    false
                },
                sampleCpuNanos = { 100_000_000L },
                sampleOutputSize = { 12L },
                sampleOutputTail = { "Sleeping...\n" },
                timeoutSeconds = 60,
                idleSeconds = 3,
                nowNanos = { now },
            )
        assertEquals(ShellWaitOutcome.IDLE_GENERIC, outcome)
    }

    @Test
    fun `await resets idle timer when cpu increases`() {
        var now = 0L
        var cpu = 0L
        val outcome =
            ShellIdleDetector.await(
                awaitStep = { _, _ ->
                    now += TimeUnit.SECONDS.toNanos(1)
                    cpu += 50_000_000L // 50 ms per step > 10 ms epsilon
                    false
                },
                sampleCpuNanos = { cpu },
                sampleOutputSize = { 0L },
                sampleOutputTail = { "" },
                timeoutSeconds = 5,
                idleSeconds = 2,
                nowNanos = { now },
            )
        assertEquals(ShellWaitOutcome.TIMED_OUT, outcome)
    }

    @Test
    fun `await falls back to output silence when cpu is null`() {
        var now = 0L
        val outcome =
            ShellIdleDetector.await(
                awaitStep = { _, _ ->
                    now += TimeUnit.SECONDS.toNanos(1)
                    false
                },
                sampleCpuNanos = { null },
                sampleOutputSize = { 42L },
                sampleOutputTail = { "Enter value: " },
                timeoutSeconds = 60,
                idleSeconds = 3,
                nowNanos = { now },
            )
        assertEquals(ShellWaitOutcome.IDLE_PROMPT, outcome)
    }

    @Test
    fun `await skips idle detection when detectIdle is false`() {
        var now = 0L
        val outcome =
            ShellIdleDetector.await(
                awaitStep = { _, _ ->
                    now += TimeUnit.SECONDS.toNanos(1)
                    false
                },
                sampleCpuNanos = { 100_000_000L },
                sampleOutputSize = { 0L },
                sampleOutputTail = { "Password: " },
                timeoutSeconds = 5,
                detectIdle = false,
                idleSeconds = 2,
                nowNanos = { now },
            )
        assertEquals(ShellWaitOutcome.TIMED_OUT, outcome)
    }
}
