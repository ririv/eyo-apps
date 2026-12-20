package com.ririv.infinity.webui

import org.intellij.markdown.MarkdownElementTypes as Element
import org.intellij.markdown.MarkdownTokenTypes as Token
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.commonmark.CommonMarkFlavourDescriptor
import org.intellij.markdown.html.entities.Entities
import org.intellij.markdown.parser.EmptyStreamingMarkdownFile

/** Projects the live Markdown tail into plain, styled subtitle runs. */
internal class FloatingCaptionMarkdown {
    enum class Style(val wireName: String) { BOLD("bold"), ITALIC("italic"), CODE("code") }
    data class Run(val text: String, val styles: Set<Style>)
    data class Completed(val consumed: Int, val runs: List<Run>)

    private val source = StringBuilder()
    private val flavour = CommonMarkFlavourDescriptor()
    private var tree = EmptyStreamingMarkdownFile(flavour)

    fun append(delta: String) {
        source.append(delta)
        // 代理对可能跨增量；等低位到达后再把完整字符喂给解析器。
        val end = displayEnd()
        if (end > tree.endOffset) tree.append(source.substring(tree.endOffset, end))
    }

    fun reconcile(text: String) {
        if (source.length == text.length && source.startsWith(text)) return
        if (text.startsWith(source)) {
            append(text.substring(source.length))
        } else {
            reset(text)
        }
    }

    fun takeCompleted(finish: Boolean): Completed? {
        if (source.isEmpty()) return null
        val nodes = tree.children
        val displayEnd = displayEnd()
        val limit = if (displayEnd > MAX_SEGMENT) safeLimit(nodes, MAX_SEGMENT) else displayEnd
        // 只在 Markdown 块之间封段。段落里的标点和软换行都属于当前字幕。
        val boundary = nodes.firstOrNull { it.type == Token.EOL && it.endOffset <= limit }
        val end = when {
            boundary != null -> boundary.endOffset
            displayEnd >= MAX_SEGMENT -> limit
            finish -> source.length
            else -> return null
        }
        val runs = project(nodes, minOf(end, displayEnd), pending = false)
        reset(source.substring(end))
        return Completed(end, runs)
    }

    fun preview(): List<Run> = project(tree.children, displayEnd(), pending = true)

    private fun reset(text: String) {
        source.clear()
        tree = EmptyStreamingMarkdownFile(flavour)
        append(text)
    }

    private fun displayEnd(): Int = source.length - if (source.lastOrNull()?.isHighSurrogate() == true) 1 else 0

    private fun safeLimit(nodes: List<ASTNode>, limit: Int): Int {
        val crossing = nodes.firstOrNull { it.startOffset < limit && limit < it.endOffset }
        if (crossing != null) {
            // 链接网址、代码和样式节点不拆开，避免下一段把语法或网址当正文展示。
            if (isAtomic(crossing)) return crossing.endOffset
            if (crossing.children.isNotEmpty()) return safeLimit(crossing.children, limit)
        }
        return if (source[limit - 1].isHighSurrogate()) limit - 1 else limit
    }

    private fun project(nodes: List<ASTNode>, end: Int, pending: Boolean): List<Run> {
        val output = Runs()

        fun render(node: ASTNode, styles: Set<Style> = emptySet(), literal: Boolean = false): Boolean {
            if (node.startOffset >= end) return false
            if (pending && !literal && isPendingMarker(node)) return false
            fun children(parts: List<ASTNode>, nextStyles: Set<Style>, literalText: Boolean) =
                parts.all { render(it, nextStyles, literalText) }
            when {
                node.type in hiddenElements || node.type in hiddenTokens -> Unit
                node.type == Element.EMPH || node.type == Element.STRONG -> {
                    val style = if (node.type == Element.EMPH) Style.ITALIC else Style.BOLD
                    return children(node.children.dropWhile { it.type == Token.EMPH }
                        .dropLastWhile { it.type == Token.EMPH }, styles + style, literal)
                }
                node.type == Element.CODE_SPAN -> {
                    val tokens = node.children.dropWhile { it.type == Token.BACKTICK }
                        .dropLastWhile { it.type == Token.BACKTICK }
                    if (tokens.isNotEmpty()) {
                        val code = source.substring(tokens.first().startOffset, minOf(tokens.last().endOffset, end))
                            .replace('\n', ' ').replace('\r', ' ')
                        val text = if (code.startsWith(' ') && code.endsWith(' ') && code.any { it != ' ' }) {
                            code.substring(1, code.length - 1)
                        } else code
                        output.append(text, styles + Style.CODE)
                    }
                }
                node.type in links -> {
                    val label = node.children.firstOrNull { it.type == Element.LINK_TEXT || it.type == Element.LINK_LABEL }
                    if (label != null) return children(label.children.drop(1).dropLast(1), styles, true)
                }
                node.type == Element.AUTOLINK -> return children(
                    node.children.filter { it.type == Token.AUTOLINK || it.type == Token.EMAIL_AUTOLINK }, styles, true,
                )
                node.children.isNotEmpty() -> return children(node.children, styles, literal)
                node.type == Token.EOL || node.type == Token.HARD_LINE_BREAK -> output.append(" ", styles)
                else -> output.append(unescape(source.substring(node.startOffset, minOf(node.endOffset, end))), styles)
            }
            return true
        }

        nodes.all { render(it) }
        return output.values(trimEnd = !pending)
    }

    private fun isAtomic(node: ASTNode): Boolean = node.type in hiddenElements || node.type in links ||
        node.type == Element.CODE_SPAN || node.type == Element.AUTOLINK ||
        (node.children.isNotEmpty() && (node.type == Element.STRONG || node.type == Element.EMPH))

    private fun isPendingMarker(node: ASTNode): Boolean = node.children.isEmpty() && when (node.type) {
        Token.EMPH, Token.BACKTICK, Token.LBRACKET, Token.LT -> true
        Token.EXCLAMATION_MARK -> node.endOffset == source.length || source.getOrNull(node.endOffset) == '['
        else -> false
    }

    private class Runs {
        private val runs = mutableListOf<Run>()
        private var length = 0

        fun append(value: String, styles: Set<Style>) {
            val text = if (runs.isEmpty()) value.trimStart() else value
            val limit = minOf(text.length, MAX_SEGMENT - length)
            val end = if (limit > 0 && text[limit - 1].isHighSurrogate()) limit - 1 else limit
            if (end == 0) return
            val last = runs.lastOrNull()
            val next = text.take(end)
            if (last?.styles == styles) runs[runs.lastIndex] = last.copy(text = last.text + next)
            else if (runs.size < 120) runs += Run(next, styles)
            else return
            length += end
        }

        fun values(trimEnd: Boolean): List<Run> {
            if (trimEnd) {
                while (runs.lastOrNull()?.text?.isBlank() == true) runs.removeAt(runs.lastIndex)
                runs.lastOrNull()?.let { runs[runs.lastIndex] = it.copy(text = it.text.trimEnd()) }
            }
            return runs
        }
    }

    private companion object {
        const val MAX_SEGMENT = 512
        val links = setOf(Element.INLINE_LINK, Element.FULL_REFERENCE_LINK, Element.SHORT_REFERENCE_LINK)
        val hiddenElements = setOf(Element.IMAGE, Element.HTML_BLOCK, Element.LINK_DEFINITION, Element.CODE_BLOCK, Element.CODE_FENCE)
        val hiddenTokens = setOf(Token.HTML_TAG, Token.ATX_HEADER, Token.SETEXT_1, Token.SETEXT_2, Token.BLOCK_QUOTE,
            Token.LIST_BULLET, Token.LIST_NUMBER, Token.HORIZONTAL_RULE)
        val escapesAndEntities = Regex("""\\([!-/:-@\[-`{-~])|&(?:#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z][a-zA-Z0-9]*);""")

        fun unescape(text: String): String = escapesAndEntities.replace(text) { match ->
            val escape = match.groups[1]?.value
            if (escape != null) escape else {
                val entity = match.value
                val code = when {
                    entity.startsWith("&#x", ignoreCase = true) -> entity.substring(3, entity.lastIndex).toIntOrNull(16)
                    entity.startsWith("&#") -> entity.substring(2, entity.lastIndex).toIntOrNull()
                    else -> Entities.map[entity]
                }
                when (code) {
                    null -> entity
                    0, in 0xD800..0xDFFF -> "\uFFFD"
                    else -> if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else "\uFFFD"
                }
            }
        }
    }
}
