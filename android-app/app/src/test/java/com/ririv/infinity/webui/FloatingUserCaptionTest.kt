package com.ririv.infinity.webui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingUserCaptionTest {
    @Test
    fun `只从已接受的用户消息提取正文 不解释 Markdown`() {
        val message = item("userMessage", part("text", "**你好**"), part("image"), part("text", "下一行"))
        assertNull(FloatingUserCaption.fromEvent(event("item/started", message)))
        assertEquals(FloatingUserCaption("item-1", "**你好**\n下一行"),
            FloatingUserCaption.fromEvent(event("item/completed", message)))
        assertNull(FloatingUserCaption.fromEvent(event("item/completed", item("agentMessage"))))
    }

    @Test
    fun `没有正文的消息不显示字幕 过长正文不截断代理对`() {
        assertNull(FloatingUserCaption.fromEvent(event("item/completed",
            item("userMessage", part("image"), part("text", "  ")))))
        val text = "字".repeat(511) + "📝余下"
        val preview = checkNotNull(FloatingUserCaption.fromEvent(event("item/completed", item("userMessage", part("text", text)))))
        assertTrue(preview.text.endsWith("字…"))
        assertEquals(512, preview.text.length)
    }

    private fun item(type: String, vararg parts: JSONObject) =
        JSONObject().put("type", type).put("id", "item-1").put("content", JSONArray(parts.toList()))

    private fun part(type: String, text: String? = null) = JSONObject().put("type", type).put("text", text)

    private fun event(method: String, item: JSONObject) =
        JSONObject().put("method", method).put("params", JSONObject().put("item", item))
}
