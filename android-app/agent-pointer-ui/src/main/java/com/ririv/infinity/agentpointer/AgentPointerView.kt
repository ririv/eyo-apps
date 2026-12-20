package com.ririv.infinity.agentpointer

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.view.View

/** Passive pointer visual for both the phone and viewport hosts. Call on the UI thread. */
class AgentPointerView(
    context: Context,
    private val fillOpacity: Float,
    private val project: (PointerPoint) -> PointerPoint?,
    private val contentClip: (() -> RectF?)? = null,
    private val onIdle: () -> Unit = {},
) : View(context) {
    private val motion = PointerMotion()
    private val glyph = AgentPointerGlyph()
    private val density = resources.displayMetrics.density
    private val wake = Runnable { invalidate() }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    fun contact(from: PointerPoint, to: PointerPoint = from, durationMillis: Long = 0L) {
        motion.contact(from, to, SystemClock.uptimeMillis(), durationMillis)
        invalidate()
    }

    fun release(pulse: Boolean) {
        motion.release(SystemClock.uptimeMillis(), pulse)
        invalidate()
    }

    fun clear() {
        removeCallbacks(wake)
        motion.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        removeCallbacks(wake)
        val now = SystemClock.uptimeMillis()
        val frame = motion.frame(now)
        if (frame == null) {
            onIdle()
            return
        }
        val point = project(frame.point) ?: run { clear(); return }
        val restore = canvas.save()
        if (contentClip != null) {
            val clip = contentClip() ?: run { canvas.restoreToCount(restore); clear(); return }
            canvas.clipRect(clip)
        }
        glyph.draw(canvas, point, density * frame.scale, fillOpacity * frame.alpha)
        canvas.restoreToCount(restore)
        motion.nextFrameDelayMillis(now)?.let { delay ->
            if (delay == 0L) postInvalidateOnAnimation() else postDelayed(wake, delay)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(wake)
        motion.clear()
        super.onDetachedFromWindow()
    }
}
