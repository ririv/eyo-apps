package com.ririv.infinity.displaytools

import com.ririv.infinity.agentviewport.AgentDisplayId
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayDynamicToolBridgeTest {
    @Test
    fun `公布 Wayland 专用命名空间，不接受旧名`() {
        val bridge = DisplayDynamicToolBridge(AgentViewportViewModel())
        val spec = bridge.dynamicTools().getJSONObject(0)
        assertEquals("wayland_display", spec.getString("name"))
        val tools = spec.getJSONArray("tools")
        assertEquals(
            setOf("open", "remote_open", "touch", "windows", "focus"),
            (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { bridge.execute(openRequest().put("namespace", "display")) }
        }
    }

    @Test
    fun `登记中的副屏不提供 Termux 路由，绑定后才返回打开成功`() = runBlocking {
        val viewport = AgentViewportViewModel()
        val bridge = DisplayDynamicToolBridge(viewport)
        val threadId = AgentViewportThreadId("thread")
        val opening = async { bridge.execute(openRequest()) }

        withTimeout(3_000) { viewport.state.first { threadId in it.workspaces } }
        assertFalse(opening.isCompleted)
        assertNull(viewport.boundWaylandDisplayForThread(threadId))

        bindDisplay(viewport).use {
            assertTrue(opening.await().response.getBoolean("success"))
            assertEquals(AgentDisplayId.Default, viewport.boundWaylandDisplayForThread(threadId))
        }
        assertNull(viewport.boundWaylandDisplayForThread(threadId))
    }

    @Test
    fun `重新打开还未绑定的最小化副屏时恢复小窗`() = runBlocking {
        val viewport = AgentViewportViewModel()
        val bridge = DisplayDynamicToolBridge(viewport)
        val threadId = AgentViewportThreadId("thread")
        viewport.openWayland(threadId)
        assertTrue(viewport.setLayout(threadId, AgentViewportLayout.MINIMIZED))

        val opening = async { bridge.execute(openRequest()) }
        withTimeout(3_000) {
            viewport.state.first { it.workspaces[threadId]?.presentation?.layout == AgentViewportLayout.WINDOWED }
        }
        assertFalse(opening.isCompleted)
        bindDisplay(viewport).use {
            assertTrue(opening.await().response.getBoolean("success"))
        }
    }

    @Test
    fun `副屏始终未绑定时报告超时`() {
        val viewport = AgentViewportViewModel()
        val bridge = DisplayDynamicToolBridge(viewport, bindingTimeoutMillis = 20)
        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { bridge.execute(openRequest()) }
        }
        assertTrue(error.message.orEmpty().contains("等待 Wayland 副屏初始化超时"))
        assertNull(viewport.boundWaylandDisplayForThread(AgentViewportThreadId("thread")))
    }

    @Test
    fun `工具说明明确宿主管理窗口且禁止重复验证`() {
        val description = DisplayDynamicToolBridge.OPEN_DESCRIPTION

        assertTrue(description.contains("通过窗口事件维护显示状态"))
        assertTrue(description.contains("图形启动命令成功后即可结束"))
        assertTrue(description.contains("不要再使用 xprop、wmctrl、截图工具或日志探测"))
        assertFalse(description.contains("Chromium"))
    }

    @Test
    fun `打开副屏的结果给出相同的终止条件`() {
        val text = DisplayDynamicToolBridge.OPEN_RESULT_TEXT

        assertTrue(text.contains("通过窗口事件维护后续窗口"))
        assertTrue(text.contains("图形启动命令成功后即可结束"))
        assertTrue(text.contains("无需设置 DISPLAY"))
    }

    private fun openRequest(): JSONObject =
        JSONObject().put("namespace", DisplayDynamicToolBridge.NAMESPACE).put("tool", "open").put("threadId", "thread")
            .put("arguments", JSONObject())

    private fun bindDisplay(viewport: AgentViewportViewModel): AutoCloseable =
        viewport.bindWaylandSession(
            AgentDisplayId.Default,
            createChannel = { error("确认绑定不应创建客户端通道") },
            createWireProxy = { error("确认绑定不应创建代理") },
            dispatchAgentInput = {},
            readWindowSnapshot = { null },
            focusWindow = { false },
        )
}
