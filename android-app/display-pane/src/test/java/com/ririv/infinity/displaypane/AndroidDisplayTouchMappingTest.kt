package com.ririv.infinity.displaypane

import android.view.InputDevice
import android.view.MotionEvent
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint
import com.ririv.infinity.virtualdisplay.AndroidTouchContact
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent
import com.ririv.infinity.virtualdisplay.DisplayContentLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AndroidDisplayTouchMappingTest {
    private val layout = DisplayContentLayout(200, 400, 800, 400)

    @Test fun mapsEveryContactAndPreservesTheChangedId() {
        val event = pointerUp(350f, 450f)
        try {
            assertEquals(
                AndroidTouchEvent.PointerUp(
                    listOf(
                        AndroidTouchContact(8, AndroidDisplayPoint(.25f, .25f), .6f, .03f),
                        AndroidTouchContact(4, AndroidDisplayPoint(.75f, .75f), .7f, .04f),
                    ),
                    changedId = 4,
                    time = 80,
                ),
                event.toAndroidDisplayTouch(layout),
            )
        } finally {
            event.recycle()
        }
    }

    @Test fun rejectsTheFrameWhenASecondFingerIsInTheLetterbox() {
        val event = pointerUp(350f, 530f)
        try {
            assertNull(event.toAndroidDisplayTouch(layout))
        } finally {
            event.recycle()
        }
    }

    private fun pointerUp(firstX: Float, secondX: Float): MotionEvent {
        val properties = arrayOf(8, 4).map { pointer ->
            MotionEvent.PointerProperties().apply {
                id = pointer
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }.toTypedArray()
        val coordinates = arrayOf(
            MotionEvent.PointerCoords().apply { x = firstX; y = 100f; pressure = .6f; size = .03f },
            MotionEvent.PointerCoords().apply { x = secondX; y = 300f; pressure = .7f; size = .04f },
        )
        val action = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        return MotionEvent.obtain(
            50, 80, action, properties.size, properties, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }
}
