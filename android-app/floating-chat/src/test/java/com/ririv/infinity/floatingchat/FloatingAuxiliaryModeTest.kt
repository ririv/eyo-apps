package com.ririv.infinity.floatingchat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.ririv.infinity.floatingchat.FloatingAuxiliaryEvent as Event
import com.ririv.infinity.floatingchat.FloatingAuxiliaryMode as Mode

class FloatingAuxiliaryModeTest {
    @Test
    fun `拖动结束后保留淡出并回到闲置`() {
        val dragging = Mode.IDLE.after(Event.DRAG_STARTED)
        val fading = dragging.after(Event.DRAG_ENDED)

        assertEquals(Mode.DRAG_TARGET, dragging)
        assertEquals(Mode.DRAG_FADE, fading)
        assertTrue(fading.showsCloseTarget)
        assertEquals(Mode.IDLE, fading.after(Event.FADE_ENDED))
    }

    @Test
    fun `编辑接管淡出且不被旧回调关闭`() {
        val fading = Mode.IDLE.after(Event.DRAG_STARTED).after(Event.DRAG_ENDED)
        val editing = fading.after(Event.EDIT_STARTED)

        assertEquals(Mode.KEYBOARD_CATCHER, editing)
        assertFalse(editing.showsCloseTarget)
        assertEquals(editing, editing.after(Event.FADE_ENDED))
        assertEquals(Mode.IDLE, editing.after(Event.EDIT_ENDED))
    }

    @Test
    fun `淡出期间重新拖动不被上一轮淡出结束关闭`() {
        val fading = Mode.IDLE.after(Event.DRAG_STARTED).after(Event.DRAG_ENDED)
        val dragging = fading.after(Event.DRAG_STARTED)

        assertEquals(Mode.DRAG_TARGET, dragging)
        assertEquals(dragging, dragging.after(Event.FADE_ENDED))
        assertEquals(Mode.IDLE, dragging.after(Event.BUBBLE_LEFT))
    }

    @Test
    fun `隐藏助手会清除编辑拦截和退出中的关闭目标`() {
        assertEquals(Mode.IDLE, Mode.KEYBOARD_CATCHER.after(Event.RESET))
        assertEquals(Mode.IDLE, Mode.DRAG_FADE.after(Event.RESET))
    }
}
