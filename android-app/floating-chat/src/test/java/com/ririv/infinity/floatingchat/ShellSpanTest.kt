package com.ririv.infinity.floatingchat

import org.junit.Assert.assertEquals
import org.junit.Test

class ShellSpanTest {
    @Test
    fun `按 UTF-16 偏移保留内外层颜色范围`() {
        val text = "\"🧪\$HOME\""
        val spans = ShellSpan.decode(intArrayOf(0, text.length, 3, 3, text.length - 1, 4), text.length)
        assertEquals(listOf(ShellToken.STRING to text, ShellToken.VARIABLE to "\$HOME"),
            spans.map { it.token to text.substring(it.start, it.endExclusive) })
    }
}
