package com.ririv.infinity.floatingchat

/** Kotlin 只校验 Rust 返回的 UTF-16 区间，不再维护 Shell 语法。 */
internal enum class ShellToken(val wireId: Int, val colorKey: String) {
    COMMENT(1, "comment"), KEYWORD(2, "keyword"), STRING(3, "string"),
    VARIABLE(4, "variable"), LITERAL(5, "literal"), TITLE(6, "title"),
}

internal data class ShellSpan(val start: Int, val endExclusive: Int, val token: ShellToken) {
    companion object {
        private val tokensById = ShellToken.entries.associateBy(ShellToken::wireId)

        fun decode(values: IntArray, textLength: Int): List<ShellSpan> {
            require(values.size % 3 == 0) { "Shell 词元回执不完整" }
            return List(values.size / 3) { index ->
                val (start, end, kind) = values.let { Triple(it[index * 3], it[index * 3 + 1], it[index * 3 + 2]) }
                require(start >= 0 && end > start && end <= textLength) { "Shell 词元超出命令范围" }
                ShellSpan(start, end, tokensById.getValue(kind))
            }
        }
    }
}

internal object NativeShellHighlight {
    init { System.loadLibrary("infinity_app_host") }

    external fun highlight(text: String): IntArray
}
