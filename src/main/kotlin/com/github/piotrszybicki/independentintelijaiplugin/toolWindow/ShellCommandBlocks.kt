package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

internal class ShellCommandBlocks(
    markdown: String,
) {
    data class CodeBlock(
        val content: String,
        val shell: Boolean,
    ) {
        var language: String = ""

        constructor(
            content: String,
            shell: Boolean,
            language: String,
        ) : this(content, shell) {
            this.language = language
        }
    }

    private val blocks = mutableListOf<CodeBlock>()

    val html: String =
        MarkdownRenderer.renderHtml(markdown) { writer, literal, language ->
            val shell = language in SHELL_LANGUAGES && literal.isNotBlank()
            if (literal.isNotBlank()) {
                val index = blocks.size
                blocks += CodeBlock(literal.trimEnd('\r', '\n'), shell, language)
                writer.raw(
                    """
                    <div class="shell-code-wrapper">
                        <pre class="shell-code-block" id="shell-command-$index">
                    """.trimIndent(),
                )
            } else {
                writer.tag("pre")
            }
            writer.tag(
                "code",
                if (language.isEmpty()) emptyMap() else mapOf("class" to "language-$language"),
            )
            writer.raw(CodeSyntaxHighlighter.highlight(literal, language))
            writer.tag("/code")
            writer.tag("/pre")
            if (literal.isNotBlank()) {
                writer.raw("</div>")
            }
        }

    val contents: List<CodeBlock> get() = blocks

    private companion object {
        val SHELL_LANGUAGES =
            setOf("sh", "shell", "bash", "zsh", "fish", "powershell", "pwsh", "ps1", "cmd", "bat", "batch")
    }
}
