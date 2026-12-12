package com.github.piotrszybicki.independentintelijaiplugin.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectSystemPromptTest {
    @Test
    fun `expands environment placeholders and preserves missing ones`() {
        val prompt =
            ProjectSystemPrompt.expand(
                "Value: \${env:CUSTOM_VALUE}; missing: \${env:MISSING}",
                environment = { name -> if (name == "CUSTOM_VALUE") "test value" else null },
            )
        assertEquals("Value: test value; missing: \${env:MISSING}", prompt)
    }

    @Test
    fun `uses JVM operating system name and version`() {
        val prompt =
            ProjectSystemPrompt.expand(
                "OS: \${sys:os.name}; version: \${sys:os.version}; missing: \${sys:missing}",
                environment = { null },
                systemProperty = { name -> mapOf("os.name" to "Windows 11", "os.version" to "10.0")[name] },
            )
        assertEquals("OS: Windows 11; version: 10.0; missing: \${sys:missing}", prompt)
    }
}
