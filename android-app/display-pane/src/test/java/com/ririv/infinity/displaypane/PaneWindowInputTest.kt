package com.ririv.infinity.displaypane

import android.hardware.display.DisplayManager
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaneWindowInputTest {
    @Test
    fun mouseButtonTransitionSurvivesWindowCoordinateTranslation() {
        val context = RuntimeEnvironment.getApplication()
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(0)
        val root = object : View(context) {
            override fun isAttachedToWindow() = true
            override fun getDisplay() = display
            override fun getLocationOnScreen(outLocation: IntArray) {
                outLocation[0] = 10
                outLocation[1] = 20
            }
        }.apply {
            layoutParams = WindowManager.LayoutParams()
            layout(0, 0, 100, 100)
        }

        val router = PaneWindowInput(display.displayId, root) { listOf(root) }
        val buttons = mutableListOf<Int>()
        root.setOnGenericMotionListener { _, event ->
            assertEquals(15f, event.x)
            assertEquals(25f, event.y)
            buttons += event.actionButton
            true
        }
        val setActionButton = MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
        for (action in listOf(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE)) {
            val event = MotionEvent.obtain(1, 2, action, 25f, 45f, 0).apply { source = InputDevice.SOURCE_MOUSE }
            try {
                setActionButton.invoke(event, MotionEvent.BUTTON_SECONDARY)
                assertTrue(router.generic(event))
                assertEquals(25f, event.x)
                assertEquals(45f, event.y)
            } finally {
                event.recycle()
            }
        }
        assertEquals(listOf(MotionEvent.BUTTON_SECONDARY, MotionEvent.BUTTON_SECONDARY), buttons)
    }
}
