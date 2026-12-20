package com.ririv.infinity.androidviewinput

import android.view.MotionEvent

/** Keeps one touch stream until its destination actually owns Android window focus. */
class WindowFocusTouchHandoff {
    private var pending: ArrayDeque<MotionEvent>? = null

    fun defer(event: MotionEvent, requestFocus: () -> Boolean): Boolean {
        if (pending == null) {
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
            if (!requestFocus()) return false
            pending = ArrayDeque()
        }
        // 提前派发可能让 WebView 启动无效的 IME 会话。焦点到达后原触摸只派发一次。
        checkNotNull(pending).addLast(MotionEvent.obtain(event))
        return true
    }

    fun deliver(dispatch: (MotionEvent) -> Unit) {
        val events = pending ?: return
        pending = null
        try {
            while (events.isNotEmpty()) {
                val event = events.removeFirst()
                try { dispatch(event) } finally { event.recycle() }
            }
        } finally { events.forEach(MotionEvent::recycle) }
    }

    fun clear() {
        pending?.forEach(MotionEvent::recycle)
        pending = null
    }
}
