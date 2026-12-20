package com.ririv.infinity.androidviewinput

/** 常用触摸序列构造器；调用方也可以直接构造任意合法的 [TouchSequence]。 */
object TouchSequences {
    fun tap(
        x: Float,
        y: Float,
        holdMillis: Long = 30L,
    ): TouchSequence {
        require(holdMillis >= 0L) { "点击时长不能为负数" }
        val contact = TouchContact(id = 0, x = x, y = y)
        return TouchSequence(
            listOf(
                TouchFrame.Down(elapsedMillis = 0L, contact = contact),
                TouchFrame.Up(elapsedMillis = holdMillis, contact = contact),
            ),
        )
    }

    fun drag(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMillis: Long,
        steps: Int,
    ): TouchSequence {
        require(durationMillis > 0L) { "拖动时长必须大于 0" }
        require(steps > 0) { "拖动步数必须大于 0" }

        val frames = buildList {
            add(TouchFrame.Down(0L, TouchContact(0, startX, startY)))
            repeat(steps) { stepIndex ->
                val progress = (stepIndex + 1).toFloat() / (steps + 1)
                add(
                    TouchFrame.Move(
                        elapsedMillis = durationMillis * (stepIndex + 1) / (steps + 1),
                        contacts = listOf(
                            TouchContact(
                                id = 0,
                                x = startX + (endX - startX) * progress,
                                y = startY + (endY - startY) * progress,
                            ),
                        ),
                    ),
                )
            }
            add(TouchFrame.Up(durationMillis, TouchContact(0, endX, endY)))
        }
        return TouchSequence(frames)
    }

    fun longPress(
        x: Float,
        y: Float,
        durationMillis: Long,
    ): TouchSequence {
        require(durationMillis > 0L) { "长按时长必须大于 0" }
        val contact = TouchContact(id = 0, x = x, y = y)
        return TouchSequence(
            listOf(
                TouchFrame.Down(elapsedMillis = 0L, contact = contact),
                TouchFrame.Up(elapsedMillis = durationMillis, contact = contact),
            ),
        )
    }

    fun pinch(
        centerX: Float,
        centerY: Float,
        startDistance: Float,
        endDistance: Float,
        durationMillis: Long,
        steps: Int,
    ): TouchSequence {
        require(startDistance > 0f && startDistance.isFinite()) { "缩放起始距离必须是正有限值" }
        require(endDistance > 0f && endDistance.isFinite()) { "缩放结束距离必须是正有限值" }
        require(durationMillis > 0L) { "缩放时长必须大于 0" }
        require(steps > 0) { "缩放步数必须大于 0" }

        fun contacts(distance: Float): List<TouchContact> {
            val offset = distance / 2f
            return listOf(
                TouchContact(id = 0, x = centerX - offset, y = centerY),
                TouchContact(id = 1, x = centerX + offset, y = centerY),
            )
        }

        val startContacts = contacts(startDistance)
        val frames = buildList {
            add(TouchFrame.Down(0L, startContacts.first()))
            add(TouchFrame.PointerDown(0L, startContacts, changedPointerId = 1))
            repeat(steps) { stepIndex ->
                val progress = (stepIndex + 1).toFloat() / steps
                val distance = startDistance + (endDistance - startDistance) * progress
                add(
                    TouchFrame.Move(
                        elapsedMillis = durationMillis * (stepIndex + 1) / steps,
                        contacts = contacts(distance),
                    ),
                )
            }
            val endContacts = contacts(endDistance)
            add(TouchFrame.PointerUp(durationMillis, endContacts, changedPointerId = 1))
            add(TouchFrame.Up(durationMillis, endContacts.first()))
        }
        return TouchSequence(frames)
    }
}
