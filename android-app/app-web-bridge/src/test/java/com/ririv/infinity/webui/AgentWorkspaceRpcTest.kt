package com.ririv.infinity.webui

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentWebPresentation
import com.ririv.infinity.agentviewport.webPresentation
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentWorkspaceRpcTest {
    @Test
    fun `放大过程中重连 WebView 仍报告正在呈现的小窗`() {
        val model = AgentViewportViewModel()
        val thread = AgentViewportThreadId("thread")
        model.openWayland(thread, "测试")
        val target = model.state.value.webPresentation as AgentWebPresentation.Workspace
        val shown = AgentWebPresentation.Windowed(thread, target.panel, target.surface)
        val posted = mutableListOf<JSONObject>()
        val rpc = AgentWorkspaceRpc(model, { posted += JSONObject(it).getJSONObject("params") }, { null })
        rpc.setPresentation(shown, setOf(thread))
        rpc.postPresentation()
        rpc.setPresentation(target, setOf(thread))
        assertEquals(listOf("windowed", "windowed", "composer"), posted.map { it.getString("mode") })
    }

    @Test
    fun `副屏缩成小窗仍报告同一画面和面板`() = runTest {
        val posted = mutableListOf<JSONObject>()
        val viewModel = AgentViewportViewModel()
        val rpc = AgentWorkspaceRpc(viewModel, { posted += JSONObject(it) }, { null })
        val params = JSONObject().put("threadId", "thread").put("type", "wayland").put("title", "测试")
        assertTrue(JSONObject(rpc.handle("i-platform/workspace/show", params, 1)!!).has("result"))
        rpc.postPresentation()
        assertEquals("host/agentViewport", posted.single().getString("method"))
        val visible = posted.single().getJSONObject("params")
        assertEquals("thread", visible.getString("threadId"))
        assertEquals("wayland", visible.getJSONObject("surface").getString("type"))
        assertEquals("thread", visible.getJSONArray("workspaceThreadIds").getString(0))

        val layout = "i-platform/workspace/layout/set"
        assertTrue(JSONObject(rpc.handle(layout, params.put("layout", "windowed"), 2)!!).has("result"))
        rpc.postPresentation()
        val windowed = posted.last().getJSONObject("params")
        assertEquals("windowed", windowed.getString("mode"))
        assertEquals("thread", windowed.getString("threadId"))
        assertEquals("thread", windowed.getJSONArray("workspaceThreadIds").getString(0))
        assertEquals("wayland", windowed.getJSONObject("surface").getString("type"))
        assertEquals("composer", windowed.getString("panel"))

        assertTrue(JSONObject(rpc.handle(layout, params.put("layout", "minimized"), 4)!!).has("result"))
        rpc.postPresentation()
        val minimized = posted.last().getJSONObject("params")
        assertEquals("minimized", minimized.getString("mode"))
        assertEquals("thread", minimized.getString("threadId"))
        assertTrue(minimized.isNull("rearTaskType"))
        assertEquals("测试", minimized.getJSONObject("task").getString("title"))
        assertEquals("wayland", minimized.getJSONObject("task").getString("type"))

        assertTrue(JSONObject(rpc.handle(layout, params.put("layout", "fullscreen").put("panel", "currentTurn"), 3)!!).has("result"))
        rpc.postPresentation()
        val restored = posted.last().getJSONObject("params")
        assertEquals("currentTurn", restored.getString("mode"))
        assertEquals("wayland", restored.getJSONObject("surface").getString("type"))
    }

    @Test
    fun `副屏截图按会话转给共享入口而非网页自己截取`() = runTest {
        val captured = mutableListOf<AgentViewportThreadId>()
        val rpc = AgentWorkspaceRpc(AgentViewportViewModel(), {}) {
            captured += it
            "data:image/png;base64,AA==".takeIf { _ -> it.value == "thread" }
        }
        val method = "i-platform/workspace/viewport/snapshot"
        val params = JSONObject().put("threadId", "thread")
        val result = JSONObject(rpc.handle(method, params, 1)!!).getJSONObject("result")
        assertEquals("data:image/png;base64,AA==", result.getString("dataUrl"))
        val error = JSONObject(rpc.handle(method, params.put("threadId", "gone"), 2)!!).getJSONObject("error")
        assertEquals(-32004, error.getInt("code"))
        assertEquals(listOf(AgentViewportThreadId("thread"), AgentViewportThreadId("gone")), captured)
        assertNull(rpc.handle("i-platform/other", params, 3))
    }
}
