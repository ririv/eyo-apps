package com.ririv.infinity.androidviewinput

/** 一个时刻处于屏幕上的触点。 */
data class TouchContact(
    val id: Int,
    val x: Float,
    val y: Float,
    val pressure: Float = 1f,
    val size: Float = 1f,
) {
    init {
        require(id >= 0) { "触点 id 不能为负数" }
        require(x.isFinite() && y.isFinite()) { "触点坐标必须是有限值" }
        require(pressure.isFinite() && pressure >= 0f) { "触点压力必须是非负有限值" }
        require(size.isFinite() && size >= 0f) { "触点尺寸必须是非负有限值" }
    }
}

/**
 * 触摸序列中的一帧。
 *
 * `contacts` 表示本帧事件发生时仍在屏幕上的全部触点；抬起帧仍包含正在抬起的触点。
 */
sealed interface TouchFrame {
    val elapsedMillis: Long
    val contacts: List<TouchContact>

    data class Down(
        override val elapsedMillis: Long,
        val contact: TouchContact,
    ) : TouchFrame {
        override val contacts: List<TouchContact> = listOf(contact)
    }

    data class PointerDown(
        override val elapsedMillis: Long,
        override val contacts: List<TouchContact>,
        val changedPointerId: Int,
    ) : TouchFrame

    data class Move(
        override val elapsedMillis: Long,
        override val contacts: List<TouchContact>,
    ) : TouchFrame

    data class PointerUp(
        override val elapsedMillis: Long,
        override val contacts: List<TouchContact>,
        val changedPointerId: Int,
    ) : TouchFrame

    data class Up(
        override val elapsedMillis: Long,
        val contact: TouchContact,
    ) : TouchFrame {
        override val contacts: List<TouchContact> = listOf(contact)
    }

    data class Cancel(
        override val elapsedMillis: Long,
        override val contacts: List<TouchContact>,
    ) : TouchFrame
}

/** 一段完整且时间有序的触摸输入。 */
class TouchSequence(
    frames: List<TouchFrame>,
) {
    val frames: List<TouchFrame> = frames.map(TouchFrame::snapshot)

    init {
        validateFrames(this.frames)
    }
}

private fun TouchFrame.snapshot(): TouchFrame = when (this) {
    is TouchFrame.Down -> copy()
    is TouchFrame.PointerDown -> copy(contacts = contacts.toList())
    is TouchFrame.Move -> copy(contacts = contacts.toList())
    is TouchFrame.PointerUp -> copy(contacts = contacts.toList())
    is TouchFrame.Up -> copy()
    is TouchFrame.Cancel -> copy(contacts = contacts.toList())
}

private fun validateFrames(frames: List<TouchFrame>) {
    require(frames.isNotEmpty()) { "触摸序列不能为空" }

    val activeContacts = linkedMapOf<Int, TouchContact>()
    var previousElapsedMillis = -1L

    frames.forEachIndexed { index, frame ->
        require(frame.elapsedMillis >= 0L) { "触摸帧时间不能为负数" }
        require(frame.elapsedMillis >= previousElapsedMillis) { "触摸帧必须按时间排序" }
        require(frame.contacts.isNotEmpty()) { "触摸帧必须包含触点" }
        require(frame.contacts.map(TouchContact::id).distinct().size == frame.contacts.size) {
            "同一帧不能包含重复触点 id"
        }

        val frameContacts = frame.contacts.associateBy(TouchContact::id)
        when (frame) {
            is TouchFrame.Down -> {
                require(index == 0 && activeContacts.isEmpty()) { "序列只能以单指按下开始" }
                activeContacts[frame.contact.id] = frame.contact
            }

            is TouchFrame.PointerDown -> {
                require(activeContacts.isNotEmpty()) { "增加触点前必须已有按下的触点" }
                require(frame.changedPointerId !in activeContacts) { "增加的触点必须是新触点" }
                require(frameContacts.keys == activeContacts.keys + frame.changedPointerId) {
                    "增加触点帧必须包含全部活动触点和新触点"
                }
                replaceContacts(activeContacts, frame.contacts)
            }

            is TouchFrame.Move -> {
                require(frameContacts.keys == activeContacts.keys) { "移动帧必须包含全部活动触点" }
                replaceContacts(activeContacts, frame.contacts)
            }

            is TouchFrame.PointerUp -> {
                require(activeContacts.size >= 2) { "多指抬起时至少要有两个活动触点" }
                require(frame.changedPointerId in activeContacts) { "抬起的触点必须处于活动状态" }
                require(frameContacts.keys == activeContacts.keys) { "抬起帧必须包含全部活动触点" }
                replaceContacts(activeContacts, frame.contacts)
                activeContacts.remove(frame.changedPointerId)
            }

            is TouchFrame.Up -> {
                require(activeContacts.size == 1 && frame.contact.id in activeContacts) {
                    "最后抬起帧必须对应唯一活动触点"
                }
                activeContacts.clear()
            }

            is TouchFrame.Cancel -> {
                require(frameContacts.keys == activeContacts.keys) { "取消帧必须包含全部活动触点" }
                activeContacts.clear()
            }
        }
        previousElapsedMillis = frame.elapsedMillis
    }

    require(activeContacts.isEmpty()) { "触摸序列必须以抬起或取消结束" }
}

private fun replaceContacts(
    target: MutableMap<Int, TouchContact>,
    contacts: List<TouchContact>,
) {
    target.clear()
    contacts.forEach { contact -> target[contact.id] = contact }
}
