package com.ririv.infinity.floatingchat

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReplyCaptionTest {
    @Test fun `按 UTF-16 边界同时保留字重斜体和等宽样式`() {
        val update = ReplyUpdate.parse(JSONObject("""
            {"id":"test","phase":"streaming","runs":[
                {"text":"🙂 ","styles":[]},
                {"text":"重点","styles":["bold","italic"]},
                {"text":" foo()","styles":["code"]}
            ]}
        """.trimIndent()))
        val caption = (update as ReplyUpdate.Write).caption
        assertEquals(ReplyPhase.STREAMING, caption.phase)
        val rendered = caption.annotatedText()
        assertEquals("🙂 重点 foo()", rendered.text)
        assertEquals(listOf(3 to 5, 5 to 11), rendered.spanStyles.map { it.start to it.end })
        assertEquals(FontWeight.Bold, rendered.spanStyles[0].item.fontWeight)
        assertEquals(FontStyle.Italic, rendered.spanStyles[0].item.fontStyle)
        assertEquals(FontFamily.Monospace, rendered.spanStyles[1].item.fontFamily)
    }

    @Test fun `桥接拒绝未知样式和空字幕`() {
        assertThrows(IllegalArgumentException::class.java) {
            ReplyUpdate.parse(JSONObject("""{"id":"x","phase":"complete","runs":[{"text":"示例","styles":["html"]}]}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReplyUpdate.parse(JSONObject("""{"id":"x","phase":"complete","runs":[]}"""))
        }
    }
}
