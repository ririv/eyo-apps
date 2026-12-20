package com.ririv.infinity.webui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingReplyStreamTest {
    @Test
    fun `流式字幕保留 Markdown 样式 完成通知不重播已经显示的前缀`() {
        val stream = FloatingReplyStream()
        fun delta(text: String) = event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", text))
        val preview = stream.accept(delta("这是 **很")).single()
        assertEquals("streaming", preview.getString("phase"))
        assertEquals("这是 ", preview.getJSONArray("runs").getJSONObject(0).getString("text"))
        val (complete, running) = stream.accept(delta("好**。\n\n下一句"))
        assertEquals(preview.getString("id"), complete.getString("id"))
        assertEquals("complete", complete.getString("phase"))
        val first = complete.getJSONArray("runs")
        assertEquals("bold", first.getJSONObject(1).getJSONArray("styles").getString(0))
        val last = stream.accept(event("item/completed", JSONObject().put("item", item("这是 **很好**。\n\n下一句")))).single()
        assertEquals(running.getString("id"), last.getString("id"))
        assertEquals("complete", last.getString("phase"))
        assertEquals("下一句", last.getJSONArray("runs").getJSONObject(0).getString("text"))
    }

    @Test
    fun `绑定后只收到旧消息完成通知时不播放历史`() {
        val stream = FloatingReplyStream()
        assertTrue(stream.accept(event("item/completed", JSONObject().put("item", item("旧回复")))).isEmpty())
    }

    @Test
    fun `无标点增量更新原字幕 丢失的尾部由已观察的快照补齐`() {
        val stream = FloatingReplyStream()
        stream.accept(event("item/started", JSONObject().put("item", item(""))))
        fun delta(text: String) = event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", text))
        val first = stream.accept(delta("准备")).single()
        val second = stream.accept(delta("整理")).single()
        assertEquals(first.getString("id"), second.getString("id"))
        assertEquals("准备整理", second.getJSONArray("runs").getJSONObject(0).getString("text"))
        assertTrue(stream.accept(delta("")).isEmpty())
        val last = stream.accept(event("item/completed", JSONObject().put("item", item("准备整理笔记")))).single()
        assertEquals(second.getString("id"), last.getString("id"))
        assertEquals("complete", last.getString("phase"))
        assertEquals("准备整理笔记", last.getJSONArray("runs").getJSONObject(0).getString("text"))
    }

    @Test
    fun `轮次结束没有消息完成通知也会封段`() {
        val stream = FloatingReplyStream()
        stream.accept(event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", "末句")))
        val last = stream.accept(event("turn/completed", JSONObject())).single()
        assertEquals("r:0", last.getString("id"))
        assertEquals("complete", last.getString("phase"))
        assertTrue(stream.accept(event("turn/completed", JSONObject())).isEmpty())
    }

    @Test
    fun `链接标签的内部标点不提前封段 网址不进入字幕`() {
        val stream = FloatingReplyStream()
        fun delta(text: String) = event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", text))
        val preview = stream.accept(delta("先看 [操作。")).single()
        assertEquals("streaming", preview.getString("phase"))
        assertEquals("先看 ", preview.getJSONArray("runs").getJSONObject(0).getString("text"))
        val complete = stream.accept(delta("](https://example.test/private)！\n\n")).single()
        assertEquals(preview.getString("id"), complete.getString("id"))
        assertEquals("complete", complete.getString("phase"))
        val runs = complete.getJSONArray("runs")
        assertEquals("先看 操作。！", (0 until runs.length()).joinToString("") { runs.getJSONObject(it).getString("text") })
    }

    @Test
    fun `未闭合代码不暴露标记 闭合后保留代码样式和内部标点`() {
        val stream = FloatingReplyStream()
        fun delta(text: String) = event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", text))
        val preview = stream.accept(delta("运行 `echo hi。")).single()
        assertEquals("运行 ", preview.getJSONArray("runs").getJSONObject(0).getString("text"))
        val final = stream.accept(delta("`。")).single()
        val code = final.getJSONArray("runs").getJSONObject(1)
        assertEquals(preview.getString("id"), final.getString("id"))
        assertEquals("echo hi。", code.getString("text"))
        assertEquals("code", code.getJSONArray("styles").getString(0))
    }

    @Test
    fun `跨增量和分段上限的代理对保持完整`() {
        val stream = FloatingReplyStream()
        fun delta(text: String) = event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", text))
        val prefix = "字".repeat(511)
        val (high, low) = "😀".toList()
        val preview = stream.accept(delta(prefix + high)).single()
        assertEquals("streaming", preview.getString("phase"))
        val (complete, running) = stream.accept(delta(low.toString())).toList()
        assertEquals(prefix, complete.getJSONArray("runs").getJSONObject(0).getString("text"))
        assertEquals("😀", running.getJSONArray("runs").getJSONObject(0).getString("text"))
    }

    @Test
    fun `过长链接不会被切成包含网址的另一条字幕`() {
        val stream = FloatingReplyStream()
        val text = "看 [操作](https://example.test/" + "a".repeat(512) + ")。然后继续"
        val captions = stream.accept(event("item/agentMessage/delta", JSONObject().put("itemId", "r").put("delta", text)))
        val content = captions.joinToString("/") { caption ->
            val runs = caption.getJSONArray("runs")
            (0 until runs.length()).joinToString("") { runs.getJSONObject(it).getString("text") }
        }
        assertEquals("看 操作/。然后继续", content)
    }

    @Test
    fun `已转义的标记和实体按纯文本展示`() {
        val stream = FloatingReplyStream()
        val caption = stream.accept(event("item/agentMessage/delta",
            JSONObject().put("itemId", "r").put("delta", "保留 \\* 和 &amp;。"))).single()
        assertEquals("streaming", caption.getString("phase"))
        assertEquals("保留 * 和 &。", caption.getJSONArray("runs").getJSONObject(0).getString("text"))
    }

    @Test fun `句号和软换行不新建字幕 空行才分段`() {
        val stream = FloatingReplyStream()
        fun delta(text: String) = stream.accept(event("item/agentMessage/delta", JSONObject().put("itemId", "a").put("delta", text)))
        val first = delta("第一句。第二句！").single()
        assertEquals("streaming", first.getString("phase"))
        val next = delta("\n仍是同段").single()
        assertEquals(first.getString("id"), next.getString("id"))
        assertEquals("第一句。第二句！ 仍是同段", next.getJSONArray("runs").getJSONObject(0).getString("text"))
        val (closed, open) = delta("\n\n下一段")
        assertEquals("complete", closed.getString("phase"))
        assertEquals("下一段", open.getJSONArray("runs").getJSONObject(0).getString("text"))
    }

    private fun item(text: String) = JSONObject().put("id", "r").put("type", "agentMessage").put("text", text)
    private fun event(method: String, params: JSONObject) = JSONObject().put("method", method).put("params", params)
}
