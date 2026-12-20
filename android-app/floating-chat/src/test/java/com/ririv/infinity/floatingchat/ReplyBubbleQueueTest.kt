package com.ririv.infinity.floatingchat

import org.junit.Assert.*
import org.junit.Test

class ReplyBubbleQueueTest {
    @Test fun `用户字幕和实时回复按收到顺序立即展示 只去重同一条消息`() {
        val queue = ReplyBubbleQueue()
        val user = UserCaption("user:u", "你好")
        val reply = reply("a:0", "你好", ReplyPhase.COMPLETE)
        queue.showUserCaption(user)
        queue.showUserCaption(user)
        queue.applyLive(listOf(ReplyUpdate.Write(reply)))
        assertEquals(listOf(user, reply), queue.visible.toList())
        assertNull(queue.showNextReplay())
    }

    @Test fun `同一消息不重复展示且队列有界`() {
        val queue = ReplyBubbleQueue()
        val messages = (1..100).map { reply("$it", "回复$it", ReplyPhase.COMPLETE) }
        queue.enqueueReplay(messages)
        assertEquals(8, queue.pendingReplay.size)
        assertEquals("93", queue.pendingReplay.first().id)
        queue.enqueueReplay(messages.takeLast(8))
        assertEquals(8, queue.pendingReplay.size)
        repeat(8) { queue.showNextReplay() }
        assertEquals(6, queue.visible.size)
        assertEquals("95", queue.visible.first().id)
        assertNull(queue.showNextReplay())
    }

    @Test fun `连续多段先写当前段 等它显示完再读下一段最新快照`() {
        val queue = ReplyBubbleQueue()
        fun write(text: String, phase: ReplyPhase = ReplyPhase.STREAMING, index: Int = 0) =
            ReplyUpdate.Write(reply("a:$index", text, phase))

        queue.applyLive(listOf(write("开")))
        assertEquals(reply("a:0", "开", ReplyPhase.STREAMING), queue.visible.single())
        queue.applyLive(listOf(write("开始整理")))
        assertEquals(reply("a:0", "开始整理", ReplyPhase.STREAMING), queue.visible.single())
        queue.applyLive(listOf(write("开始整理。", ReplyPhase.COMPLETE), write("下", index = 1)))
        assertEquals(1, queue.visible.size)
        queue.applyLive(listOf(write("下一步", index = 1), write("迟到的增量"), ReplyUpdate.Remove("a:0")))
        queue.release("a:0")
        assertEquals(reply("a:0", "开始整理。", ReplyPhase.COMPLETE), queue.visible.first())
        assertEquals(reply("a:1", "下一步", ReplyPhase.STREAMING), queue.visible.last())
        assertTrue(queue.pendingReplay.isEmpty())
    }

    @Test fun `移除队首草稿后自动接上未撤回的下一段`() {
        val queue = ReplyBubbleQueue()
        queue.applyLive(listOf("a", "b", "c").map {
            ReplyUpdate.Write(reply(it, it, ReplyPhase.STREAMING))
        })
        queue.applyLive(listOf(ReplyUpdate.Remove("b"), ReplyUpdate.Remove("a")))
        assertEquals("c", queue.visible.single().id)
    }

    @Test fun `实时增量跳过补播积压`() {
        val queue = ReplyBubbleQueue()
        val old = reply("previous:0", "已经补播", ReplyPhase.COMPLETE)
        val draft = reply("new:0", "正", ReplyPhase.STREAMING)
        queue.enqueueReplay(listOf(old, reply("previous:1", "还在排队", ReplyPhase.COMPLETE)))
        assertEquals(old, queue.showNextReplay())
        queue.applyLive(listOf(ReplyUpdate.Write(draft)))
        assertEquals(listOf(old, draft), queue.visible.toList())
        assertNull(queue.showNextReplay())
    }

    @Test fun `未完成草稿被撤去后可以用原标识重新展示`() {
        val queue = ReplyBubbleQueue()
        val draft = reply("a", "这是草稿", ReplyPhase.STREAMING)
        queue.applyLive(listOf(ReplyUpdate.Write(draft)))
        queue.applyLive(listOf(ReplyUpdate.Remove("a")))
        assertTrue(queue.visible.isEmpty())
        queue.applyLive(listOf(ReplyUpdate.Write(draft)))
        assertEquals(draft, queue.visible.single())
    }

    private fun reply(id: String, text: String, phase: ReplyPhase) =
        ReplyBubble(id, listOf(ReplyRun(text, emptySet())), phase)
}
