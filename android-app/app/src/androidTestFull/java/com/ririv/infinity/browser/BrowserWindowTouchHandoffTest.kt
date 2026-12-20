package com.ririv.infinity.browser

import android.os.SystemClock
import android.view.MotionEvent
import com.ririv.infinity.androidviewinput.WindowFocusTouchHandoff
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserWindowTouchHandoffTest {
    @Test fun waitingForFocusReplaysOneCompleteTap() {
        val handoff = WindowFocusTouchHandoff()
        val downTime = SystemClock.uptimeMillis()
        val delivered = mutableListOf<Int>()
        event(downTime, MotionEvent.ACTION_DOWN) {
            assertTrue(handoff.defer(it) { true })
        }
        event(downTime, MotionEvent.ACTION_UP) {
            assertTrue(handoff.defer(it) { error("一次手势只能发起一次焦点交接") })
        }
        handoff.deliver { delivered += it.actionMasked }
        handoff.deliver { delivered += it.actionMasked }
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), delivered)
    }

    @Test fun stoppingActivityDiscardsItsPendingTouch() {
        val handoff = WindowFocusTouchHandoff()
        val downTime = SystemClock.uptimeMillis()
        event(downTime, MotionEvent.ACTION_DOWN) {
            assertTrue(handoff.defer(it) { true })
        }
        handoff.clear()
        handoff.deliver { error("旧 Activity 停止后不能分发其触摸") }
        event(downTime, MotionEvent.ACTION_DOWN) {
            assertFalse(handoff.defer(it) { false })
        }
    }

    @Test fun focusMayArriveBeforeTheFingerIsLifted() {
        val handoff = WindowFocusTouchHandoff()
        val delivered = mutableListOf<Int>()
        val downTime = SystemClock.uptimeMillis()
        event(downTime, MotionEvent.ACTION_DOWN) {
            assertTrue(handoff.defer(it) { true })
        }
        handoff.deliver { delivered += it.actionMasked }
        assertEquals(listOf(MotionEvent.ACTION_DOWN), delivered)
        event(downTime, MotionEvent.ACTION_UP) {
            assertFalse(handoff.defer(it) { error("焦点交接后继续正常派发") })
        }
    }

    private fun event(downTime: Long, action: Int, use: (MotionEvent) -> Unit) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 20f, 40f, 0)
        try { use(event) } finally { event.recycle() }
    }
}
