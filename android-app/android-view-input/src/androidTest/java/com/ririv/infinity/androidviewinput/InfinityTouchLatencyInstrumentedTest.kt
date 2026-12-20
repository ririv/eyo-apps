package com.ririv.infinity.androidviewinput

import android.graphics.Bitmap
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 与系统 FrameTimeline 联合分析；不把注入返回或截图完成时间当作呈现时间。 */
@RunWith(AndroidJUnit4::class)
class InfinityTouchLatencyInstrumentedTest {
    private enum class TouchState { IDLE, PRESSED }

    @Test fun recordAlternatingDragTrials() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("infinityLatency") == "true")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val context = InstrumentationRegistry.getInstrumentation().context
        val baseline = requireNotNull(automation.takeScreenshot())
        val width = baseline.width
        val height = baseline.height
        // 每个 instrumentation 进程只跑短组；完整统计由多次显式运行汇总。
        val trials = args.getString("trials", "4").toInt()
        require(trials in 1..4)
        val directory = File(context.cacheDir, "touch-latency").apply { mkdirs() }
        fun save(bitmap: Bitmap, name: String) = File(directory, name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        save(baseline, "before.png")
        baseline.recycle()
        Log.i("InfinityTouchLatency", "begin trials=$trials traceEnabled=${Trace.isEnabled()}")
        repeat(trials) { trial ->
            var state = TouchState.IDLE
            val startY = if (trial % 2 == 0) 0.6f else 0.4f
            val endY = if (trial % 2 == 0) 0.4f else 0.6f
            val down = SystemClock.uptimeMillis()
            fun inject(action: Int, y: Float, phase: String) {
                Trace.beginSection("InfinityLatency:$trial:$phase")
                val eventTime = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(down, eventTime, action, width * 0.5f, height * y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                Log.i("InfinityTouchLatency", "trial=$trial phase=$phase eventUptimeMs=$eventTime")
                try { assertTrue(automation.injectInputEvent(event, true)) }
                finally { event.recycle(); Trace.endSection() }
            }
            try {
                inject(MotionEvent.ACTION_DOWN, startY, "down")
                state = TouchState.PRESSED
                SystemClock.sleep(80)
                inject(MotionEvent.ACTION_MOVE, endY, "move")
                SystemClock.sleep(220)
                if (trial == 0) {
                    requireNotNull(automation.takeScreenshot()).also { save(it, "first-held.png"); it.recycle() }
                }
                inject(MotionEvent.ACTION_UP, endY, "up")
                state = TouchState.IDLE
                SystemClock.sleep(280)
            } finally {
                if (state == TouchState.PRESSED) inject(MotionEvent.ACTION_CANCEL, endY, "cancel")
            }
        }
        Log.i("InfinityTouchLatency", "end trials=$trials")
    }
}
