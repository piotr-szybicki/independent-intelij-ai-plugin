package com.github.piotrszybicki.independentintelijaiplugin.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectSystemPromptTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `reads complete prompt on every request`() {
        val file = temp.newFile("AGENT.MD")
        file.writeText("First prompt\n")
        assertEquals("First prompt\n", ProjectSystemPrompt.read(temp.root.toPath()))
        file.writeText("Updated prompt\n")
        assertEquals("Updated prompt\n", ProjectSystemPrompt.read(temp.root.toPath()))
    }

    @Test
    fun `rejects missing prompt`() {
        assertThrows(IllegalArgumentException::class.java) { ProjectSystemPrompt.read(temp.root.toPath()) }
    }

    @Test
    fun `expands environment placeholders and preserves missing ones`() {
        temp.newFile("AGENT.MD").writeText("Value: \${env:CUSTOM_VALUE}; missing: \${env:MISSING}")
        val prompt =
            ProjectSystemPrompt.read(temp.root.toPath(), environment = { name ->
                if (name == "CUSTOM_VALUE") "test value" else null
            })
        assertEquals("Value: test value; missing: \${env:MISSING}", prompt)
    }

    @Test
    fun `uses JVM operating system name and version`() {
        temp.newFile("AGENT.MD").writeText("OS: \${sys:os.name}; version: \${sys:os.version}; missing: \${sys:missing}")
        val prompt =
            ProjectSystemPrompt.read(
                temp.root.toPath(),
                environment = { null },
                systemProperty = { name -> mapOf("os.name" to "Windows 11", "os.version" to "10.0")[name] },
            )
        assertEquals("OS: Windows 11; version: 10.0; missing: \${sys:missing}", prompt)
    }
}
