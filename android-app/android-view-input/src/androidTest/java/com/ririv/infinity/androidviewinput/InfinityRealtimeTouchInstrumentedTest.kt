package com.ririv.infinity.androidviewinput

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 显式设备验收：运行前须在真实 Infinity 的 Android 副屏打开可滚动列表。 */
@RunWith(AndroidJUnit4::class)
class InfinityRealtimeTouchInstrumentedTest {
    private enum class TouchState { IDLE, PRESSED }
    @Test fun scrollChangesBeforeTheFingerIsReleased() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("infinityRealtimeTouch") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val before = requireNotNull(automation.takeScreenshot())
        val width = before.width
        val height = before.height
        val down = SystemClock.uptimeMillis()
        var y = height * 0.65f
        var state = TouchState.IDLE
        fun event(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, width * 0.5f, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue("系统未接受用户侧触摸", automation.injectInputEvent(event, true)) }
            finally { event.recycle() }
        }
        val directory = File(instrumentation.context.cacheDir, "realtime-touch").apply { mkdirs() }
        fun save(bitmap: Bitmap, name: String) = File(directory, name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        try {
            event(MotionEvent.ACTION_DOWN)
            state = TouchState.PRESSED
            repeat(25) { index ->
                SystemClock.sleep(16)
                y = height * (0.65f - 0.4f * (index + 1) / 25)
                event(MotionEvent.ACTION_MOVE)
            }
            // 仍按住，再给显示管线 150ms；旧的抬手重放实现此时不会滚动。
            SystemClock.sleep(150)
            val held = requireNotNull(automation.takeScreenshot())
            save(before, "before.png")
            save(held, "held.png")
            var changed = 0
            var sampled = 0
            for (x in width / 10 until width * 4 / 5 step 8) {
                for (sampleY in height / 5 until height * 7 / 10 step 8) {
                    sampled++
                    if (before.getPixel(x, sampleY) != held.getPixel(x, sampleY)) changed++
                }
            }
            val ratio = changed.toDouble() / sampled
            android.util.Log.i("InfinityRealtimeTouchTest", "抬手前内容变化比例=$ratio，观察耗时=${SystemClock.uptimeMillis() - down}ms")
            held.recycle()
            assertTrue("手指未抬起时内容未滚动：变化比例=$ratio", ratio > 0.02)
            event(MotionEvent.ACTION_UP)
            state = TouchState.IDLE
        } finally {
            if (state == TouchState.PRESSED) event(MotionEvent.ACTION_CANCEL)
            before.recycle()
        }
    }
}
