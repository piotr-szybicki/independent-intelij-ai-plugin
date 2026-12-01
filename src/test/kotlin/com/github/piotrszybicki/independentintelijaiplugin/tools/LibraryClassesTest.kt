package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryClassesTest {
    @Test
    fun `suggestions use simple name rank and cap distinct definitions`() {
        val error = "Original lookup error."
        val candidates =
            (1..7).map { LibraryClasses.Suggestion("other.Item$it", "/other/$it.py") } +
                listOf(
                    LibraryClasses.Suggestion("pkg.impl.Thing", "/pkg/impl.py", "pkg.Thing"),
                    LibraryClasses.Suggestion("pkg.impl.Thing", "/pkg/impl.py", "pkg.Thing"),
                )
        var term = ""
        val result =
            classNotFoundWithSuggestions(error, "pkg.Thing") {
                term = it
                candidates
            }
        assertEquals("Thing", term)
        assertTrue(result.startsWith(error))
        assertTrue(result.indexOf("pkg.impl.Thing") < result.indexOf("other.Item"))
        assertTrue(result.contains("Definition source: /pkg/impl.py\n  Public import: pkg.Thing"))
        assertEquals(5, Regex("- Qualified name:").findAll(result).count())
        assertEquals(1, Regex("Definition source: /pkg/impl.py").findAll(result).count())
    }

    @Test
    fun `empty and failed suggestion searches preserve original error`() {
        val error = "Original lookup error."
        val expected = "$error\n\nNo suggestions are available."
        assertEquals(expected, classNotFoundWithSuggestions(error, "Thing") { emptyList() })
        assertEquals(expected, classNotFoundWithSuggestions(error, "Thing") { error("index failed") })
    }

    @Test
    fun `selected source path identifies one JDK archive`() {
        val source = "C:/jdks/jdk-21/lib/src.zip!/java.base/java/lang/String.java"
        assertTrue(LibraryClasses.matchesSourcePath(source, source))
        assertTrue(LibraryClasses.matchesSourcePath(source, source.replace('/', '\\')))
        assertFalse(
            LibraryClasses.matchesSourcePath(source, "C:/jdks/jdk-25/lib/src.zip!/java.base/java/lang/String.java"),
        )
    }

    @Test
    fun `recognizes Python class declarations with an exact name`() {
        val pattern = LibraryClasses.pythonClassPattern("BaseTool")
        assertTrue(pattern.containsMatchIn("class BaseTool(BaseModel):\n    pass"))
        assertTrue(pattern.containsMatchIn("class BaseTool:\n    pass"))
        assertFalse(pattern.containsMatchIn("class BaseToolkit:\n    pass"))
        assertFalse(pattern.containsMatchIn("def BaseTool():\n    pass"))
    }

    @Test
    fun `re-export is not mistaken for Python class definition`() {
        val pattern = LibraryClasses.pythonClassPattern("ToolErrorMiddleware")
        assertFalse(pattern.containsMatchIn("from .tool_error import ToolErrorMiddleware"))
        assertTrue(pattern.containsMatchIn("class ToolErrorMiddleware(AgentMiddleware):\n    pass"))
        assertFalse(pattern.containsMatchIn("class ToolErrorMiddlewareExtra:\n    pass"))
    }

    @Test
    fun `matches qualified Python classes against module paths`() {
        assertTrue(
            LibraryClasses.matchesPythonPath(
                "C:\\project\\.venv\\Lib\\site-packages\\langchain_core\\tools\\base.py",
                "BaseTool",
                "langchain_core.tools.base.BaseTool",
            ),
        )
        assertTrue(LibraryClasses.matchesPythonPath("/env/pkg/__init__.pyi", "Thing", "pkg.Thing"))
        assertFalse(LibraryClasses.matchesPythonPath("/env/other/base.py", "BaseTool", "pkg.base.BaseTool"))
        assertFalse(LibraryClasses.matchesPythonPath("/env/pkg/base.py", "Other", "pkg.base.BaseTool"))
        assertFalse(LibraryClasses.matchesPythonPath("/env/notpkg/base.py", "BaseTool", "pkg.base.BaseTool"))
    }
}
