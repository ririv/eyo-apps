package com.ririv.infinity.displaypane

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DisplayPaneInputGateTest {
    @Test
    fun previewCancelsTheCurrentTouchAndBlocksNewTouchUntilInteractionReturns() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val actions = mutableListOf<Int>()
        val content = object : View(activity) {
            init { isFocusableInTouchMode = true }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                actions += event.actionMasked
                return true
            }
        }
        val gate = DisplayPaneInputGate(activity, content)
        activity.setContentView(gate)
        val size = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
        gate.measure(size, size)
        gate.layout(0, 0, 100, 100)
        fun send(action: Int) {
            val event = MotionEvent.obtain(0, 0, action, 20f, 20f, 0)
            try { assertTrue(gate.dispatchTouchEvent(event)) } finally { event.recycle() }
        }

        assertTrue(content.requestFocus())
        send(MotionEvent.ACTION_DOWN)
        gate.interaction = DisplayPaneInteraction.PREVIEW_ONLY
        assertFalse(content.hasFocus())
        assertFalse(content.requestFocus())
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, gate.importantForAccessibility)
        send(MotionEvent.ACTION_UP)
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), actions)

        gate.interaction = DisplayPaneInteraction.INTERACTIVE
        assertTrue(content.requestFocus())
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), actions)
        controller.pause().stop().destroy()
    }
}
