package com.ririv.infinity.floatingchat

import org.junit.Assert.*
import org.junit.Test

class CaptionRevealTest {
    @Test fun `首字立即显示且慢速增量无需等标点`() {
        val cursor = CaptionReveal()
        assertEquals(1, cursor.advance("先", 0))
        assertEquals(2, cursor.advance("先看", 300))
        assertEquals(3, cursor.advance("先看这", 600))
    }

    @Test fun `快速快照不能重置时钟或直接跳到句尾`() {
        val cursor = CaptionReveal()
        assertEquals(1, cursor.advance("同一行", 0))
        assertEquals(1, cursor.advance("同一行内容", 15))
        assertEquals(2, cursor.advance("同一行内容继续", 40))
        assertEquals(3, cursor.advance("同一行内容继续。", 80))
        assertEquals(8, cursor.advance("同一行内容继续。", 400))
    }

    @Test fun `大块合并不会整段闪现 四秒内追上 新草稿可缩短`() {
        val cursor = CaptionReveal()
        val text = "字幕".repeat(90)
        assertTrue(cursor.advance(text, 0) in 1 until text.length)
        assertTrue(cursor.advance(text, 700) in 2 until text.length)
        assertEquals(text.length, cursor.advance(text, 4000))
        assertEquals(1, cursor.advance("新", 4010))
    }

    @Test fun `不拆开代理对或组合音标`() {
        val cursor = CaptionReveal()
        val text = "🎵e\u0301。"
        assertEquals(2, cursor.advance(text, 0))
        assertEquals(4, cursor.advance(text, 40))
        assertEquals(5, cursor.advance(text, 80))
    }
}
