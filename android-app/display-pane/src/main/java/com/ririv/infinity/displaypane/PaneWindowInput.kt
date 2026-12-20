package com.ririv.infinity.displaypane

import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.annotation.RequiresApi

/** 只路由本进程、指定副屏的窗口；手势归属从按下保持到结束。 */
@RequiresApi(29)
internal class PaneWindowInput(private val displayId: Int, private val base: View,
    private val roots: () -> List<View> = { WindowInspector.getGlobalWindowViews() }) {
    private sealed interface Gesture {
        data object Idle : Gesture
        data class Captured(val root: View) : Gesture
        data object Cancelled : Gesture
    }
    private var gesture: Gesture = Gesture.Idle
    private var hoverRoot: View? = null
    private fun windows() = roots().filter { it.isAttachedToWindow && it.visibility == View.VISIBLE && it.display?.displayId == displayId }
    val editorRoot get() = windows().lastOrNull { focusable(it) } ?: base
    private fun params(view: View) = view.layoutParams as WindowManager.LayoutParams
    private fun focusable(view: View) = params(view).flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0

    private fun bounds(view: View): Rect {
        val position = IntArray(2)
        view.getLocationOnScreen(position)
        return Rect(position[0], position[1], position[0] + view.width, position[1] + view.height)
    }

    private fun target(x: Float, y: Float) = windows().asReversed().firstOrNull { root ->
        val flags = params(root).flags
        flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0 &&
            (bounds(root).contains(x.toInt(), y.toInt()) || flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL == 0)
    }

    fun touch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gesture = target(event.x, event.y)?.let(Gesture::Captured) ?: Gesture.Cancelled
        }
        val current = gesture
        val handled = when (current) {
            is Gesture.Captured -> {
                if (!current.root.isAttachedToWindow) { gesture = Gesture.Cancelled; true }
                else dispatch(event, current.root) { root, local -> root.dispatchTouchEvent(local) }
            }
            Gesture.Cancelled -> true
            Gesture.Idle -> false
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) gesture = Gesture.Idle
        return handled
    }

    fun generic(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_HOVER_EXIT) {
            val previous = hoverRoot
            hoverRoot = null
            return previous?.takeIf(View::isAttachedToWindow)?.let { dispatchGeneric(event, it) } == true
        }
        val root = target(event.x, event.y)
        if (action == MotionEvent.ACTION_HOVER_ENTER || action == MotionEvent.ACTION_HOVER_MOVE) {
            val previous = hoverRoot
            if (previous !== root) {
                hoverRoot = root
                if (previous?.isAttachedToWindow == true) {
                    dispatch(event, previous) { view, local ->
                        local.action = MotionEvent.ACTION_HOVER_EXIT
                        view.dispatchGenericMotionEvent(local)
                    }
                }
            }
        }
        return root?.let { dispatchGeneric(event, it) } == true
    }

    private fun dispatchGeneric(event: MotionEvent, root: View): Boolean =
        dispatch(event, root) { view, local -> view.dispatchGenericMotionEvent(local) }

    private fun dispatch(event: MotionEvent, root: View, send: (View, MotionEvent) -> Boolean): Boolean {
        val local = MotionEvent.obtain(event)
        val frame = bounds(root)
        local.offsetLocation(-frame.left.toFloat(), -frame.top.toFloat())
        return try { send(root, local) } finally { local.recycle() }
    }

    fun key(event: KeyEvent) = editorRoot.dispatchKeyEvent(event)
    fun back(): Boolean {
        val root = windows().lastOrNull { it !== base && focusable(it) } ?: return false
        val time = SystemClock.uptimeMillis()
        val down = root.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0))
        val up = root.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
        return down || up
    }
}
