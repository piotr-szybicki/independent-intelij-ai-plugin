package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellCommandBlocksTest {
    @Test
    fun `tables render alongside shell blocks with inline formatting and escaped pipes`() {
        val markdown = "| Name | Value |\n| :--- | ---: |\n| **One** | a\\|b |\n\n```bash\necho ok\n```"
        val blocks = ShellCommandBlocks(markdown)
        for (html in listOf(blocks.html, MarkdownRenderer.toHtml(markdown))) {
            assertTrue(html.contains("<table>"))
            assertTrue(html.contains("<strong>One</strong>"))
            assertTrue(html.contains("a|b"))
            assertTrue(html.contains("align=\"right\""))
        }
        assertEquals(listOf(ShellCommandBlocks.CodeBlock("echo ok", true)), blocks.contents)
    }

    @Test
    fun `each shell block gets its own exact command without the fence newline`() {
        val blocks =
            ShellCommandBlocks("```bash\necho '<hello>'\nprintf world\n```\n\n```powershell\nGet-Location\n```")
        assertEquals(
            listOf(
                ShellCommandBlocks.CodeBlock("echo '<hello>'\nprintf world", true),
                ShellCommandBlocks.CodeBlock("Get-Location", true),
            ),
            blocks.contents,
        )
        assertTrue(blocks.html.contains("&lt;hello&gt;"))
        assertTrue(blocks.html.contains("id=\"shell-command-1\""))
    }

    @Test
    fun `source code unlabelled and indented blocks are copyable without terminal controls`() {
        val blocks = ShellCommandBlocks("```kotlin\nprintln(1)\n```\n\n```\nexample output\n```\n\n    indented")
        assertEquals(
            listOf(
                ShellCommandBlocks.CodeBlock("println(1)", false),
                ShellCommandBlocks.CodeBlock("example output", false),
                ShellCommandBlocks.CodeBlock("indented", false),
            ),
            blocks.contents,
        )
        assertTrue(blocks.html.contains("id=\"shell-command-2\""))
    }
}
