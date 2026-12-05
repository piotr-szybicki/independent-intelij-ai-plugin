package com.github.piotrszybicki.independentintelijaiplugin.toolWindow

import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.renderer.html.HtmlWriter

object MarkdownRenderer {
    internal val extensions = listOf(TablesExtension.create())
    private val parser: Parser = Parser.builder().extensions(extensions).build()
    private val defaultRenderer: HtmlRenderer = createRenderer(null)

    fun toHtml(markdown: String): String = defaultRenderer.render(parser.parse(markdown)).trim()

    internal fun renderHtml(
        markdown: String,
        renderCodeBlock: (HtmlWriter, String, String) -> Unit,
    ): String = createRenderer(renderCodeBlock).render(parser.parse(markdown)).trim()

    private fun createRenderer(customCodeBlock: ((HtmlWriter, String, String) -> Unit)?): HtmlRenderer =
        HtmlRenderer
            .builder()
            .extensions(extensions)
            .escapeHtml(true)
            .nodeRendererFactory { context ->
                object : NodeRenderer {
                    override fun getNodeTypes(): Set<Class<out Node>> =
                        setOf(
                            FencedCodeBlock::class.java,
                            IndentedCodeBlock::class.java,
                            Code::class.java,
                            Text::class.java,
                        )

                    override fun render(node: Node) {
                        val writer = context.writer
                        when (node) {
                            is Code ->
                                writer.raw(ChatFileLinks.renderInlineCode(node.literal, isInsideLink(node)))

                            is Text ->
                                writer.raw(ChatFileLinks.renderPlainText(node.literal, isInsideLink(node)))

                            else -> {
                                val fenced = node as? FencedCodeBlock
                                val literal = fenced?.literal ?: (node as IndentedCodeBlock).literal
                                val language =
                                    fenced
                                        ?.info
                                        .orEmpty()
                                        .trim()
                                        .substringBefore(' ')
                                        .lowercase()
                                if (customCodeBlock != null) {
                                    customCodeBlock(writer, literal, language)
                                } else {
                                    renderDefaultCodeBlock(writer, literal, language)
                                }
                            }
                        }
                    }
                }
            }.build()

    private fun isInsideLink(node: Node): Boolean {
        var current = node.parent
        while (current != null) {
            if (current is Link) return true
            current = current.parent
        }
        return false
    }

    private fun renderDefaultCodeBlock(
        writer: HtmlWriter,
        literal: String,
        language: String,
    ) {
        writer.line()
        writer.tag("pre")
        writer.tag(
            "code",
            if (language.isEmpty()) emptyMap() else mapOf("class" to "language-$language"),
        )
        writer.raw(CodeSyntaxHighlighter.highlight(literal, language))
        writer.tag("/code")
        writer.tag("/pre")
        writer.line()
    }

    fun normalizeQuoteFences(markdown: String): String {
        if (!markdown.contains("'''")) return markdown
        var inBacktickFence = false
        var inQuoteFence = false
        return markdown.lines().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("```") && !inQuoteFence -> {
                    inBacktickFence = !inBacktickFence
                    line
                }

                trimmed.startsWith("'''") && !inBacktickFence -> {
                    inQuoteFence = !inQuoteFence
                    line.replaceFirst("'''", "```")
                }

                else -> line
            }
        }
    }
}
