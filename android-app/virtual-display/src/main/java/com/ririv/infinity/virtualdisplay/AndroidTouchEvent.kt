package com.ririv.infinity.virtualdisplay

const val MAX_ANDROID_TOUCH_CONTACTS = 16

data class AndroidTouchContact(
    val id: Int,
    val point: AndroidDisplayPoint,
    val pressure: Float = 1f,
    val size: Float = 1f,
) {
    init {
        require(id in 0..31) { "Android 触点 ID 超出范围" }
        require(pressure.isFinite() && pressure >= 0f) { "触点压力无效" }
        require(size.isFinite() && size >= 0f) { "触点尺寸无效" }
    }
}

/** 用户实时触摸；时间采用设备 uptime，与 Agent 的完整手势指令分开。 */
sealed interface AndroidTouchEvent {
    val time: Long

    /** 抬起帧包含正在抬起的触点，其他触点继续处于按下状态。 */
    sealed interface Continuation : AndroidTouchEvent {
        val contacts: List<AndroidTouchContact>
    }

    data class Down(val contact: AndroidTouchContact, override val time: Long) : AndroidTouchEvent {
        constructor(point: AndroidDisplayPoint, time: Long) : this(AndroidTouchContact(0, point), time)
    }

    data class PointerDown(
        override val contacts: List<AndroidTouchContact>,
        val changedId: Int,
        override val time: Long,
    ) : Continuation

    data class Move(override val contacts: List<AndroidTouchContact>, override val time: Long) : Continuation {
        constructor(point: AndroidDisplayPoint, time: Long) : this(listOf(AndroidTouchContact(0, point)), time)
    }

    data class PointerUp(
        override val contacts: List<AndroidTouchContact>,
        val changedId: Int,
        override val time: Long,
    ) : Continuation

    data class Up(val contact: AndroidTouchContact, override val time: Long) : Continuation {
        constructor(point: AndroidDisplayPoint, time: Long) : this(AndroidTouchContact(0, point), time)
        override val contacts get() = listOf(contact)
    }

    data class Cancel(override val time: Long) : AndroidTouchEvent
}

/** 只合并尚未发送的相邻 MOVE，终结事件与下一次 DOWN 保持顺序。 */
class AndroidTouchQueue {
    private val events = ArrayDeque<AndroidTouchEvent>()
    @Synchronized fun offer(event: AndroidTouchEvent) {
        if (event is AndroidTouchEvent.Move && events.lastOrNull() is AndroidTouchEvent.Move) events.removeLast()
        check(events.size < 32) { "副屏输入通道拥塞，手势已取消" }
        events.addLast(event)
    }
    @Synchronized fun poll(): AndroidTouchEvent? = events.removeFirstOrNull()
}
