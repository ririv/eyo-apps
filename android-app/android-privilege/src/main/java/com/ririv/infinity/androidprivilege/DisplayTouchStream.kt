package com.ririv.infinity.androidprivilege

import com.ririv.infinity.virtualdisplay.AndroidTouchContact
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent

/** 系统明确拒绝注入，不等于事件已接受但绘制尚未完成。 */
internal class InputInjectionRejected : IllegalStateException("系统拒绝副屏输入")

internal sealed interface TouchPhase {
    data object Down : TouchPhase
    data class PointerDown(val index: Int) : TouchPhase
    data object Move : TouchPhase
    data class PointerUp(val index: Int) : TouchPhase
    data object Up : TouchPhase
    data object Cancel : TouchPhase
}

/** 一次触摸流的状态与平台注入分离，拒绝 DOWN 后不伪造一个已按下的指针。 */
internal class DisplayTouchStream(private val emit: (Long, Long, TouchPhase, List<AndroidTouchContact>) -> Unit) {
    private sealed interface State {
        data object Idle : State
        data class Pressed(val down: Long, val time: Long, val contacts: List<AndroidTouchContact>) : State
        data object Closed : State
    }
    private var state: State = State.Idle
    val idle get() = state == State.Idle

    fun touch(event: AndroidTouchEvent) {
        check(state != State.Closed) { "实时输入通道已关闭" }
        val before = state
        when (event) {
            is AndroidTouchEvent.Down -> {
                check(before == State.Idle) { "上一个触摸尚未结束" }
                val contacts = listOf(event.contact)
                state = State.Pressed(event.time, event.time, contacts)
                try { emit(event.time, event.time, TouchPhase.Down, contacts) }
                catch (rejected: InputInjectionRejected) { state = State.Idle; throw rejected }
            }
            is AndroidTouchEvent.Continuation -> {
                check(before is State.Pressed) { "触摸尚未按下" }
                continueTouch(before, event)
            }
            is AndroidTouchEvent.Cancel -> if (before is State.Pressed) {
                emit(before.down, maxOf(event.time, before.time), TouchPhase.Cancel, before.contacts)
                state = State.Idle
            }
        }
    }

    private fun continueTouch(before: State.Pressed, event: AndroidTouchEvent.Continuation) {
        require(event.time >= before.time) { "触摸事件顺序无效" }
        val activeIds = before.contacts.mapTo(mutableSetOf(), AndroidTouchContact::id)
        val contacts = event.contacts
        val ids = contacts.mapTo(mutableSetOf(), AndroidTouchContact::id)
        require(contacts.size == ids.size) { "触摸帧中有重复的触点 ID" }
        val phase = when (event) {
            is AndroidTouchEvent.PointerDown -> {
                require(event.changedId !in activeIds && ids == activeIds + event.changedId) {
                    "增加触点的事件必须包含之前的触点和新触点"
                }
                TouchPhase.PointerDown(contacts.indexOfFirst { it.id == event.changedId })
            }
            is AndroidTouchEvent.Move -> {
                require(ids == activeIds) { "移动帧必须包含全部活动触点" }
                TouchPhase.Move
            }
            is AndroidTouchEvent.PointerUp -> {
                require(ids.size >= 2 && ids == activeIds && event.changedId in ids) { "多指抬起事件的触点无效" }
                TouchPhase.PointerUp(contacts.indexOfFirst { it.id == event.changedId })
            }
            is AndroidTouchEvent.Up -> {
                require(ids == activeIds) { "最后抬起必须对应唯一活动触点" }
                TouchPhase.Up
            }
        }
        emit(before.down, event.time, phase, contacts)
        state = when (event) {
            is AndroidTouchEvent.Up -> State.Idle
            is AndroidTouchEvent.PointerUp ->
                State.Pressed(before.down, event.time, contacts.filterNot { it.id == event.changedId })
            else -> State.Pressed(before.down, event.time, contacts)
        }
    }

    fun close(time: Long) {
        val before = state
        state = State.Closed
        if (before is State.Pressed) emit(before.down, maxOf(time, before.time), TouchPhase.Cancel, before.contacts)
    }
}
