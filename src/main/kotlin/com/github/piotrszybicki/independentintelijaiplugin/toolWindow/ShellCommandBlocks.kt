package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.parser.Parser
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlRenderer

internal class ShellCommandBlocks(
    markdown: String,
) {
    data class CodeBlock(
        val content: String,
        val shell: Boolean,
    )

    private val blocks = mutableListOf<CodeBlock>()

    val html: String =
        HtmlRenderer
            .builder()
            .extensions(MarkdownRenderer.extensions)
            .escapeHtml(true)
            .nodeRendererFactory { context ->
                object : NodeRenderer {
                    override fun getNodeTypes(): Set<Class<out Node>> =
                        setOf(FencedCodeBlock::class.java, IndentedCodeBlock::class.java)

                    override fun render(node: Node) {
                        val block = node as? FencedCodeBlock
                        val literal = block?.literal ?: (node as IndentedCodeBlock).literal
                        val language =
                            block
                                ?.info
                                .orEmpty()
                                .trim()
                                .substringBefore(' ')
                                .lowercase()
                        val writer = context.writer
                        val shell = language in SHELL_LANGUAGES && literal.isNotBlank()
                        if (literal.isNotBlank()) {
                            val index = blocks.size
                            blocks += CodeBlock(literal.trimEnd('\r', '\n'), shell)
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
                        writer.text(literal)
                        writer.tag("/code")
                        writer.tag("/pre")
                        if (literal.isNotBlank()) {
                            writer.raw("</div>")
                        }
                    }
                }
            }.build()
            .render(
                Parser
                    .builder()
                    .extensions(MarkdownRenderer.extensions)
                    .build()
                    .parse(markdown),
            ).trim()

    val contents: List<CodeBlock> get() = blocks

    private companion object {
        val SHELL_LANGUAGES =
            setOf("sh", "shell", "bash", "zsh", "fish", "powershell", "pwsh", "ps1", "cmd", "bat", "batch")
    }
}
