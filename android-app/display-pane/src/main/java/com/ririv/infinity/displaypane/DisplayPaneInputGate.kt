package com.ririv.infinity.displaypane

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout

enum class DisplayPaneInteraction { INTERACTIVE, PREVIEW_ONLY }

/** Gates local input at the view boundary, without affecting Agent tools or the retained surface. */
internal class DisplayPaneInputGate(context: Context, content: View) : FrameLayout(context) {
    private var touchDownTime: Long? = null

    var interaction: DisplayPaneInteraction = DisplayPaneInteraction.INTERACTIVE
        set(value) {
            if (field == value) return
            field = value
            when (value) {
                DisplayPaneInteraction.PREVIEW_ONLY -> {
                    cancelTouch()
                    descendantFocusability = FOCUS_BLOCK_DESCENDANTS
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    findFocus()?.let { focused ->
                        focused.windowToken?.let { token ->
                            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(token, 0)
                        }
                        focused.clearFocus()
                    }
                }
                DisplayPaneInteraction.INTERACTIVE -> {
                    descendantFocusability = FOCUS_AFTER_DESCENDANTS
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
                }
            }
        }

    init {
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (interaction == DisplayPaneInteraction.PREVIEW_ONLY) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> touchDownTime = event.downTime
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touchDownTime = null
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        interaction == DisplayPaneInteraction.PREVIEW_ONLY || super.dispatchGenericMotionEvent(event)

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        interaction == DisplayPaneInteraction.PREVIEW_ONLY || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        interaction == DisplayPaneInteraction.PREVIEW_ONLY || super.dispatchKeyEvent(event)

    private fun cancelTouch() {
        val downTime = touchDownTime ?: return
        touchDownTime = null
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try {
            super.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}
