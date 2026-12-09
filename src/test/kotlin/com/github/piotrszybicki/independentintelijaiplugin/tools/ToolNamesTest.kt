package com.github.piotrszybicki.independentintelijaiplugin.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolNamesTest {
    @Test
    fun `current maps renamed tools to their corrected names`() {
        assertEquals("web_search", ToolNames.current("web_serch"))
        assertEquals("get_class_structure", ToolNames.current("get_class_sturcture"))
    }

    @Test
    fun `current leaves current and unknown tool names unchanged`() {
        assertEquals("web_search", ToolNames.current("web_search"))
        assertEquals("get_class_structure", ToolNames.current("get_class_structure"))
        assertEquals("read_project_file", ToolNames.current("read_project_file"))
        assertEquals("custom_tool", ToolNames.current("custom_tool"))
    }

    @Test
    fun `ToolCatalog parse resolves legacy misspelled tool names`() {
        assertEquals(
            setOf("web_search", "get_class_structure"),
            ToolCatalog.parse("web_serch,get_class_sturcture"),
        )
    }
}
