package com.github.piotrszybicki.independentintelijaiplugin.tools

import com.intellij.build.DefaultBuildDescriptor
import com.intellij.build.FilePosition
import com.intellij.build.events.MessageEvent
import com.intellij.build.events.StartBuildEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class RebuildDiagnosticsTest {
    @Test
    fun `collects only matching error events with file locations and details`() {
        val id = Any()
        val diagnostics = RebuildDiagnostics(id)
        val error =
            MessageEvent
                .builder("Unresolved reference", MessageEvent.Kind.ERROR)
                .withFilePosition(FilePosition(Path.of("Example.kt"), 6, 2))
                .withParentId(id)
                .withGroup("compiler")
                .withDescription("Unresolved reference: missingName")
                .build()
        diagnostics.accept(id, error)
        diagnostics.accept(id, error)
        diagnostics.accept(
            Any(),
            MessageEvent
                .builder("unrelated", MessageEvent.Kind.ERROR)
                .withParentId(id)
                .withGroup("compiler")
                .withDescription("unrelated")
                .build(),
        )
        diagnostics.accept(
            id,
            MessageEvent
                .builder("warning", MessageEvent.Kind.WARNING)
                .withParentId(id)
                .withGroup("compiler")
                .withDescription("warning")
                .build(),
        )

        val result = diagnostics.failureMessage()
        assertTrue(result.contains("Example.kt:7:3"))
        assertTrue(result.contains("Unresolved reference: missingName"))
        assertFalse(result.contains("unrelated"))
        assertFalse(result.contains("warning"))
        assertTrue(result.indexOf("Example.kt") == result.lastIndexOf("Example.kt"))
    }

    @Test
    fun `reports when no diagnostics are available and when output is limited`() {
        val id = Any()
        val diagnostics = RebuildDiagnostics(id)
        assertTrue(diagnostics.failureMessage().contains("did not provide"))
        repeat(51) { index ->
            diagnostics.accept(
                id,
                MessageEvent
                    .builder("error $index", MessageEvent.Kind.ERROR)
                    .withParentId(id)
                    .withGroup("compiler")
                    .withDescription("")
                    .build(),
            )
        }
        assertTrue(diagnostics.failureMessage().contains("1 additional error(s) omitted"))
    }

    @Test
    fun `labels uncorrelated errors and excludes them when several builds start`() {
        val diagnostics = RebuildDiagnostics(Any())
        val first = Any()
        diagnostics.accept(
            first,
            StartBuildEvent.builder("start", DefaultBuildDescriptor(first, "Build", ".", 0)).build(),
        )
        diagnostics.accept(
            first,
            MessageEvent
                .builder("error one", MessageEvent.Kind.ERROR)
                .withParentId(first)
                .withGroup("compiler")
                .withDescription("")
                .build(),
        )
        assertTrue(diagnostics.failureMessage().contains("did not identify it as this rebuild"))
        assertTrue(diagnostics.failureMessage().contains("error one"))

        val second = Any()
        diagnostics.accept(
            second,
            StartBuildEvent.builder("start", DefaultBuildDescriptor(second, "Build", ".", 0)).build(),
        )
        assertFalse(diagnostics.failureMessage().contains("error one"))
        assertTrue(diagnostics.failureMessage().contains("did not provide"))
    }
}
