package com.ririv.infinity.webui

import com.ririv.infinity.floatingchat.FloatingRowStatus
import com.ririv.infinity.webui.NativeAppServerClient.ThreadSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingConversationStatusesTest {
    @Test
    fun `待处理覆盖运行 运行覆盖未读 选中后清除未读`() {
        val statuses = FloatingConversationStatuses()
        val active = entry("a", NativeThreadActivity.ACTIVE)
        statuses.update(active.copy(pendingRequest = true), selected = "b")
        assertEquals(FloatingRowStatus.PENDING, statuses.project()["a"])
        statuses.update(active, selected = "b")
        assertEquals(FloatingRowStatus.RUNNING, statuses.project()["a"])
        statuses.update(entry("a"), selected = "b")
        assertEquals(FloatingRowStatus.UNREAD, statuses.project()["a"])
        statuses.read("a")
        assertEquals(null, statuses.project()["a"])
    }

    @Test
    fun `选中会话完成和首次观测空闲都不算未读`() {
        val statuses = FloatingConversationStatuses()
        statuses.update(entry("a", NativeThreadActivity.ACTIVE), selected = "a")
        statuses.update(entry("a"), selected = "a")
        statuses.update(entry("b"), selected = "a")
        assertEquals(emptyMap<String, FloatingRowStatus>(), statuses.project())
    }

    @Test
    fun `孙会话待处理归到根 轮次结束但终端存活仍是运行`() {
        val statuses = FloatingConversationStatuses()
        statuses.update(entry("root"), selected = null)
        statuses.update(entry("child", parent = "root"), selected = null)
        val grandchild = entry("grandchild", NativeThreadActivity.ACTIVE, parent = "child")
        statuses.update(grandchild.copy(pendingRequest = true), selected = null)
        assertEquals(FloatingRowStatus.PENDING, statuses.project()["root"])
        val terminalOnly = entry("grandchild", parent = "child").copy(terminal = true)
        statuses.update(terminalOnly, selected = null)
        assertEquals(FloatingRowStatus.RUNNING, statuses.project()["root"])
        statuses.update(terminalOnly.copy(terminal = false), selected = null)
        assertEquals(FloatingRowStatus.UNREAD, statuses.project()["root"])
        statuses.read("grandchild")
        assertEquals(null, statuses.project()["root"])
    }

    @Test
    fun `关闭不生成未读 归档的中间节点不再汇总孙会话`() {
        val statuses = FloatingConversationStatuses()
        statuses.update(entry("root"), selected = null)
        statuses.update(entry("child", parent = "root"), selected = null)
        val grandchild = entry("grandchild", NativeThreadActivity.ACTIVE, parent = "child")
        statuses.update(grandchild, selected = null)
        statuses.close("grandchild")
        assertEquals(null, statuses.project()["root"])
        statuses.update(grandchild, selected = null)
        statuses.remove("child")
        assertEquals(null, statuses.project()["root"])
    }

    private fun entry(id: String, activity: NativeThreadActivity = NativeThreadActivity.IDLE, parent: String? = null) =
        FloatingConversationStatuses.Entry(ThreadSummary(id, id, activity, parent == null, parentThreadId = parent),
            terminal = false, pendingRequest = false)
}
