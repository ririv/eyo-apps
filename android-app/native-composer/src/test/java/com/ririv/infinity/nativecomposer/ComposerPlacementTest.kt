package com.ririv.infinity.nativecomposer

import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerPlacementTest {
    @Test
    fun `键盘未显示时保留导航安全区`() {
        assertEquals(72, ComposerPlacement.bottomInset(0, 72))
    }

    @Test
    fun `键盘动画逐帧使用系统当前值不重复叠加安全区`() {
        val frames = listOf(0, 100, 340, 780, 1050, 780, 340, 100, 0)
        assertEquals(
            listOf(72, 100, 340, 780, 1050, 780, 340, 100, 72),
            frames.map { ComposerPlacement.bottomInset(it, 72) },
        )
    }
}
