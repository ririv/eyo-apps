package com.ririv.infinity.androidprivilege

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.KeyEvent
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidTouchContact
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent

/** 只在 shell/root 进程创建；所有输入共用显示器校验和系统注入。 */
internal class DisplayInputInjector private constructor(private val target: Target) : DisplayInputSink {
    private sealed interface Target {
        val displayId: Int
        val width: Int
        val height: Int
        fun validate()
        data class Owned(val ownerUid: Int, val info: AndroidDisplayInfo) : Target {
            override val displayId get() = info.displayId
            override val width get() = info.width
            override val height get() = info.height
            override fun validate() { check(OwnedAndroidDisplay(ownerUid).info(displayId) == info) { "副屏内容尺寸已变化，手势已取消" } }
        }
        data class Primary(val geometry: PrimaryScreenGeometry) : Target {
            override val displayId get() = android.view.Display.DEFAULT_DISPLAY
            override val width get() = geometry.width
            override val height get() = geometry.height
            override fun validate() = geometry.requireCurrent()
        }
    }
    constructor(ownerUid: Int, info: AndroidDisplayInfo) : this(Target.Owned(ownerUid, info))
    companion object {
        fun primary(geometry: PrimaryScreenGeometry) = DisplayInputInjector(Target.Primary(geometry))
    }
    private val managerClass = Class.forName(if (Build.VERSION.SDK_INT >= 34) "android.hardware.input.InputManagerGlobal" else "android.hardware.input.InputManager")
    private val manager = managerClass.getMethod("getInstance").invoke(null)
    private val inject = managerClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    private val setDisplayId = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    private val stream = DisplayTouchStream { down, time, phase, contacts ->
        motion(down, time, when (phase) {
            TouchPhase.Down -> MotionEvent.ACTION_DOWN
            is TouchPhase.PointerDown ->
                MotionEvent.ACTION_POINTER_DOWN or (phase.index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            TouchPhase.Move -> MotionEvent.ACTION_MOVE
            is TouchPhase.PointerUp ->
                MotionEvent.ACTION_POINTER_UP or (phase.index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            TouchPhase.Up -> MotionEvent.ACTION_UP
            TouchPhase.Cancel -> MotionEvent.ACTION_CANCEL
        }, contacts)
    }
    init { validate() }

    private fun validate() {
        target.validate()
    }

    @Synchronized override fun touch(event: AndroidTouchEvent) {
        validate()
        if (event is AndroidTouchEvent.Down && target is Target.Owned) {
            check(DisplayActivityTasks().list().any { it.displayId == target.displayId && it.visible }) {
                "Android 副屏没有可见应用窗口，请先成功启动应用"
            }
        }
        stream.touch(event)
    }

    @Synchronized override fun key(code: Int) {
        check(stream.idle) { "不能在触摸期间插入 Agent 按键" }
        require(code in 0..400)
        validate()
        val time = SystemClock.uptimeMillis()
        try { native(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0)) }
        finally { native(KeyEvent(time, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0)) }
    }

    private fun native(event: InputEvent) {
        setDisplayId.invoke(event, target.displayId)
        if (inject.invoke(manager, event, 1) != true) throw InputInjectionRejected()
    }

    private fun motion(down: Long, time: Long, action: Int, contacts: List<AndroidTouchContact>) {
        val properties = Array(contacts.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = contacts[index].id
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(contacts.size) { index ->
            val contact = contacts[index]
            MotionEvent.PointerCoords().apply {
                x = contact.point.x * (target.width - 1)
                y = contact.point.y * (target.height - 1)
                pressure = contact.pressure
                size = contact.size
            }
        }
        val event = MotionEvent.obtain(
            down, time, action, contacts.size, properties, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            // 等待注入结果，不把事件被接受伪装成应用已完成绘制。
            native(event)
        } finally { event.recycle() }
    }

    @Synchronized override fun close() {
        stream.close(SystemClock.uptimeMillis())
    }
}
