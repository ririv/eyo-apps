package com.ririv.infinity.androidviewinput

import android.os.Handler
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import java.util.ArrayDeque

enum class TouchDispatchFailure {
    TARGET_UNAVAILABLE,
    TARGET_CHANGED,
}

sealed interface TouchDispatchResult {
    data object Completed : TouchDispatchResult

    data class Failed(val reason: TouchDispatchFailure) : TouchDispatchResult
}

fun interface TouchDispatcher {
    fun dispatch(sequence: TouchSequence, onResult: (TouchDispatchResult) -> Unit)
}

/**
 * 把触摸序列按真实时间派发给一个 Android [View]。
 *
 * 同一个派发器提交的序列会依次执行，避免两段独立触摸在同一目标上交错。
 */
class ViewTouchDispatcher(
    private val mainHandler: Handler,
    private val targetProvider: () -> View?,
    private val eventDispatcher: (View, MotionEvent) -> Boolean = { view, event -> view.dispatchTouchEvent(event) },
) : TouchDispatcher {
    private data class Request(
        val sequence: TouchSequence,
        val onResult: (TouchDispatchResult) -> Unit,
    )

    private data class ActiveRequest(
        val request: Request,
        val target: View,
        val downTime: Long,
        var activeContacts: List<TouchContact> = emptyList(),
    )

    private val pendingRequests = ArrayDeque<Request>()
    private var activeRequest: ActiveRequest? = null

    override fun dispatch(
        sequence: TouchSequence,
        onResult: (TouchDispatchResult) -> Unit,
    ) {
        mainHandler.post {
            pendingRequests.addLast(Request(sequence, onResult))
            startNextRequest()
        }
    }

    private fun startNextRequest() {
        if (activeRequest != null) return

        val request = pendingRequests.pollFirst() ?: return
        val target = targetProvider()
        if (target == null) {
            request.onResult(TouchDispatchResult.Failed(TouchDispatchFailure.TARGET_UNAVAILABLE))
            startNextRequest()
            return
        }

        val active = ActiveRequest(
            request = request,
            target = target,
            downTime = SystemClock.uptimeMillis(),
        )
        activeRequest = active
        scheduleFrame(active, frameIndex = 0)
    }

    private fun scheduleFrame(active: ActiveRequest, frameIndex: Int) {
        val frame = active.request.sequence.frames[frameIndex]
        val dispatchAt = active.downTime + frame.elapsedMillis
        mainHandler.postAtTime(
            {
                if (activeRequest !== active) return@postAtTime
                if (targetProvider() !== active.target) {
                    cancelActiveContacts(active)
                    finish(active, TouchDispatchResult.Failed(TouchDispatchFailure.TARGET_CHANGED))
                    return@postAtTime
                }

                val event = frame.toMotionEvent(active.downTime, dispatchAt)
                eventDispatcher(active.target, event)
                event.recycle()
                active.activeContacts = frame.activeContactsAfterDispatch()

                val nextFrameIndex = frameIndex + 1
                if (nextFrameIndex == active.request.sequence.frames.size) {
                    finish(active, TouchDispatchResult.Completed)
                } else {
                    scheduleFrame(active, nextFrameIndex)
                }
            },
            dispatchAt,
        )
    }

    private fun cancelActiveContacts(active: ActiveRequest) {
        if (active.activeContacts.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val cancel = TouchFrame.Cancel(
            elapsedMillis = now - active.downTime,
            contacts = active.activeContacts,
        ).toMotionEvent(active.downTime, now)
        eventDispatcher(active.target, cancel)
        cancel.recycle()
        active.activeContacts = emptyList()
    }

    private fun finish(active: ActiveRequest, result: TouchDispatchResult) {
        check(activeRequest === active) { "只能结束当前触摸请求" }
        activeRequest = null
        try {
            active.request.onResult(result)
        } finally {
            startNextRequest()
        }
    }
}

private fun TouchFrame.toMotionEvent(downTime: Long, eventTime: Long): MotionEvent {
    val action = when (this) {
        is TouchFrame.Down -> MotionEvent.ACTION_DOWN
        is TouchFrame.PointerDown -> pointerAction(MotionEvent.ACTION_POINTER_DOWN, changedPointerId)
        is TouchFrame.Move -> MotionEvent.ACTION_MOVE
        is TouchFrame.PointerUp -> pointerAction(MotionEvent.ACTION_POINTER_UP, changedPointerId)
        is TouchFrame.Up -> MotionEvent.ACTION_UP
        is TouchFrame.Cancel -> MotionEvent.ACTION_CANCEL
    }
    val properties = contacts.map { contact ->
        MotionEvent.PointerProperties().apply {
            id = contact.id
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }.toTypedArray()
    val coordinates = contacts.map { contact ->
        MotionEvent.PointerCoords().apply {
            x = contact.x
            y = contact.y
            pressure = contact.pressure
            size = contact.size
        }
    }.toTypedArray()

    return MotionEvent.obtain(
        downTime,
        eventTime,
        action,
        contacts.size,
        properties,
        coordinates,
        0,
        0,
        1f,
        1f,
        0,
        0,
        InputDevice.SOURCE_TOUCHSCREEN,
        0,
    )
}

private fun TouchFrame.pointerAction(action: Int, changedPointerId: Int): Int {
    val pointerIndex = contacts.indexOfFirst { contact -> contact.id == changedPointerId }
    check(pointerIndex >= 0) { "触摸帧中找不到变化的触点" }
    return action or (pointerIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
}

private fun TouchFrame.activeContactsAfterDispatch(): List<TouchContact> = when (this) {
    is TouchFrame.Down -> contacts
    is TouchFrame.PointerDown -> contacts
    is TouchFrame.Move -> contacts
    is TouchFrame.PointerUp -> contacts.filterNot { contact -> contact.id == changedPointerId }
    is TouchFrame.Up,
    is TouchFrame.Cancel,
    -> emptyList()
}
