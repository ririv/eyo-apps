package com.ririv.infinity.androidprivilege

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayForegroundAppTest {
    @Test fun `标注只认唯一可见的主屏顶层应用 不使用启动页猜测`() {
        val main = task(12, 0, true, "base").copy(topComponent = "target/.Active")
        val other = main.copy(id = 13)
        assertEquals(main, singleVisiblePrimaryTask(listOf(main, other.copy(displayId = 2), other.copy(visible = false))))
        assertNull(singleVisiblePrimaryTask(listOf(main, other)))
        assertNull(singleVisiblePrimaryTask(listOf(main.copy(topComponent = null))))
        assertNull(singleVisiblePrimaryTask(emptyList()))
    }

    private fun task(id: Int, display: Int, visible: Boolean, pkg: String?) =
        DisplayActivityTasks.Task(id, display, visible, setOf("base.package"), pkg)

    @Test fun observesTheTopPackageOfTheFirstVisibleTaskOnTheOwnedDisplay() {
        val primary = task(1, 0, true, "primary.app")
        val hidden = task(2, 11, false, "hidden.app")
        val first = task(3, 11, true, "app.qq")
        val second = task(4, 11, true, "app.other")
        assertEquals(3, focusedDisplayTask(listOf(primary, hidden, first, second), 11))
        assertEquals(4, focusedDisplayTask(listOf(primary, hidden, second, first), 11))
    }

    @Test fun doesNotBorrowAnAppFromAnotherDisplay() {
        assertNull(focusedDisplayTask(listOf(task(1, 0, true, "primary.app")), 11))
    }
}
