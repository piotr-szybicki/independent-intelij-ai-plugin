package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryClassesTest {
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
