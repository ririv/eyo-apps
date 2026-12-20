package com.ririv.infinity.floatingchat

import org.junit.Assert.*
import org.junit.Test

class FloatingWindowGeometryTest {
    @Test fun `手势遇到布局未稳定的浮窗仍需避让 已确认没有遮挡则不用`() {
        assertTrue(FloatingTouchAreas.Unsettled.mayBlock { error("不可使用未稳定的坐标") })
        assertFalse(FloatingTouchAreas.Measured(emptyList()).mayBlock { true })
    }

    @Test fun `底栏避让不叠加用户已有的较高位置`() {
        assertEquals(62, floatingWindowBottom(0, 700, 0, 10, 0, 52))
        assertEquals(310, floatingWindowBottom(300, 700, 0, 10, 0, 52))
    }
    @Test fun `键盘暂时抬高窗口收起后恢复用户原位`() {
        assertEquals(310, floatingWindowBottom(300, 700, 0, 10, 0, 52))
        assertEquals(462, floatingWindowBottom(300, 700, 0, 10, 400, 52))
        assertEquals(310, floatingWindowBottom(300, 700, 0, 10, 0, 52))
    }
    @Test fun `聊天编辑隐藏底栏且窗口停在键盘上方`() {
        assertEquals(410, floatingWindowBottom(0, 700, 0, 10, 400, 0))
    }
    @Test fun `拖动显示夹取不改变用户意图`() {
        assertEquals(710, floatingWindowBottom(900, 700, 0, 10, 0, 0))
        assertEquals(10, floatingWindowBottom(-900, 700, 0, 10, 0, 0))
    }
    @Test fun `运行结束保持未读直到阅读`() {
        assertEquals(ChatActivity.RUNNING, updateChatActivity(ChatActivity.IDLE, true, false))
        assertEquals(ChatActivity.UNREAD, updateChatActivity(ChatActivity.RUNNING, false, false))
        assertEquals(ChatActivity.UNREAD, updateChatActivity(ChatActivity.UNREAD, false, false))
        assertEquals(ChatActivity.IDLE, updateChatActivity(ChatActivity.UNREAD, false, true))
    }
}
