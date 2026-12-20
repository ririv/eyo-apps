package com.ririv.infinity.floatingchat

import android.graphics.Rect
import android.view.Choreographer
import android.view.View
import android.view.WindowManager

/** Evaluates a gesture against the current touchable windows on demand. */
typealias TouchObstructionQuery = (intersects: (Rect) -> Boolean) -> Boolean

internal sealed interface FloatingTouchAreas {
    data object Unsettled : FloatingTouchAreas
    data class Measured(val rects: List<Rect>) : FloatingTouchAreas

    fun mayBlock(intersects: (Rect) -> Boolean): Boolean = when (this) {
        Unsettled -> true
        is Measured -> rects.any(intersects)
    }
}

/** Reads window hit areas only after their most recent layout or visibility update has settled. */
internal class FloatingTouchAreaTracker {
    private val choreographer = Choreographer.getInstance()
    private var awaitingFrame = false
    private var changed = false
    private val settle = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            // 第一次回调可能在窗口遍历前；等到下一个未被改动的帧再读取。
            if (changed) {
                changed = false
                choreographer.postFrameCallback(this)
            } else awaitingFrame = false
        }
    }

    fun changed() {
        changed = true
        if (!awaitingFrame) {
            awaitingFrame = true
            choreographer.postFrameCallback(settle)
        }
    }

    fun snapshot(vararg windows: Pair<View, WindowManager.LayoutParams>): FloatingTouchAreas {
        if (awaitingFrame) return FloatingTouchAreas.Unsettled
        val areas = mutableListOf<Rect>()
        for ((view, params) in windows) {
            if (view.visibility != View.VISIBLE ||
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0
            ) continue
            if (!view.isAttachedToWindow || view.windowVisibility != View.VISIBLE ||
                view.isLayoutRequested || view.width == 0 || view.height == 0
            ) return FloatingTouchAreas.Unsettled
            val screen = IntArray(2)
            val local = IntArray(2)
            view.getLocationOnScreen(screen)
            view.getLocationInWindow(local)
            // 两套坐标的差值是窗口原点，不会跟着卡片内部的缩放转场移动。
            val left = screen[0] - local[0]
            val top = screen[1] - local[1]
            areas.add(Rect(left, top, left + view.width, top + view.height))
        }
        return FloatingTouchAreas.Measured(areas)
    }

    fun close() {
        choreographer.removeFrameCallback(settle)
    }
}
