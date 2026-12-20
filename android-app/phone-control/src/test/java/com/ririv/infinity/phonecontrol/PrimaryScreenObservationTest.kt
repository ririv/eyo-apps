package com.ririv.infinity.phonecontrol

import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PrimaryScreenObservationTest {
    private val geometry = PrimaryScreenGeometry(1080, 1920, 0)
    private val scope = PrimaryScreenObservation.Scope("thread", 2, Any())

    @Test
    fun `只有原会话权限版本和连接能引用截图`() {
        val observation = PrimaryScreenObservation()
        val screenshot = PrimaryScreenObservation.Target.Screenshot(geometry)
        val id = observation.record(scope, screenshot)
        assertEquals(screenshot, observation.requireTarget(scope) { id })
        for (other in listOf(scope.copy(threadId = "other"), scope.copy(revision = 3), scope.copy(connection = Any()))) {
            val error = assertThrows(IllegalStateException::class.java) { observation.requireTarget(other) { id } }
            assertEquals("主屏观察已失效，请重新截图或读取控件树", error.message)
        }
    }

    @Test
    fun `重新观察开始即吊销旧坐标标识且控件树绑定窗口`() {
        val observation = PrimaryScreenObservation()
        val previousId = observation.record(scope, PrimaryScreenObservation.Target.Screenshot(geometry))
        observation.clear()
        assertEquals("请先截取手机主屏或读取控件树", assertThrows(IllegalStateException::class.java) {
            observation.requireTarget(scope) { previousId }
        }.message)
        val newGeometry = PrimaryScreenGeometry(1920, 1080, 1)
        val tree = PrimaryScreenObservation.Target.UiTree(newGeometry, windowId = 17)
        val newId = observation.record(scope, tree)
        assertNotEquals(previousId, newId)
        assertThrows(IllegalStateException::class.java) { observation.requireTarget(scope) { previousId } }
        assertEquals(tree, observation.requireTarget(scope) { newId })
    }

    @Test
    fun `标注只能使用当前会话当前观察绑定的窗口`() {
        val observation = PrimaryScreenObservation()
        val screenshot = PrimaryScreenObservation.Target.Screenshot(geometry)
        val anchor = GuidanceAnchor.Window(17, 4)
        val id = observation.record(scope, screenshot, anchor)
        assertEquals(geometry to anchor, observation.requireGuidance(scope, id))
        assertThrows(IllegalStateException::class.java) { observation.requireGuidance(scope.copy(threadId = "other"), id) }
        val nextId = observation.record(scope, screenshot)
        assertThrows(IllegalStateException::class.java) { observation.requireGuidance(scope, id) }
        assertThrows(IllegalStateException::class.java) { observation.requireGuidance(scope, nextId) }
    }
}
