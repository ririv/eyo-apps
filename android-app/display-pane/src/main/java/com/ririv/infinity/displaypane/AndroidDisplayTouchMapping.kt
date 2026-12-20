package com.ririv.infinity.displaypane

import android.view.MotionEvent
import com.ririv.infinity.virtualdisplay.AndroidTouchContact
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent
import com.ririv.infinity.virtualdisplay.DisplayContentLayout

/** Maps all contacts in a preview sample into the Android virtual display. */
internal fun MotionEvent.toAndroidDisplayTouch(layout: DisplayContentLayout): AndroidTouchEvent? {
    val contacts = List(pointerCount) { index ->
        val point = layout.contentPoint(getX(index), getY(index)) ?: return null
        AndroidTouchContact(getPointerId(index), point, getPressure(index), getSize(index))
    }
    return when (actionMasked) {
        MotionEvent.ACTION_DOWN -> AndroidTouchEvent.Down(contacts.single(), eventTime)
        MotionEvent.ACTION_POINTER_DOWN -> AndroidTouchEvent.PointerDown(contacts, getPointerId(actionIndex), eventTime)
        MotionEvent.ACTION_MOVE -> AndroidTouchEvent.Move(contacts, eventTime)
        MotionEvent.ACTION_POINTER_UP -> AndroidTouchEvent.PointerUp(contacts, getPointerId(actionIndex), eventTime)
        MotionEvent.ACTION_UP -> AndroidTouchEvent.Up(contacts.single(), eventTime)
        else -> error("不支持的 Android 副屏触摸动作 $actionMasked")
    }
}
