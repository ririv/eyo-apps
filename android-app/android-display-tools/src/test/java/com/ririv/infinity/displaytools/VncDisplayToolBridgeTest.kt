package com.ririv.infinity.displaytools

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentVncAuthentication
import com.ririv.infinity.agentviewport.AgentVncButton
import com.ririv.infinity.agentviewport.AgentVncGeometry
import com.ririv.infinity.agentviewport.AgentVncInput
import com.ririv.infinity.agentviewport.AgentVncPoint
import com.ririv.infinity.agentviewport.AgentVncStatus
import com.ririv.infinity.agentviewport.AgentVncRoute
import com.ririv.infinity.agentviewport.AgentVncTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VncDisplayToolBridgeTest {
    @Test
    fun `注册独立工具组 连接清单没有凭据字段`() {
        val namespace = Fake().bridge().dynamicTools().getJSONObject(0)
        assertEquals("vnc_display", namespace.getString("name"))
        val tools = namespace.getJSONArray("tools")
        val list = (0 until tools.length()).map(tools::getJSONObject)
        assertEquals(listOf("connect", "status", "screenshot", "input", "disconnect"), list.map { it.getString("name") })
        val connect = list.first().getJSONObject("inputSchema")
        assertEquals(setOf("host", "port", "auth", "sshEnvironmentId"), connect.getJSONObject("properties").keys().asSequence().toSet())
        assertFalse(connect.getBoolean("additionalProperties"))
        val input = list[3].getJSONObject("inputSchema").getJSONObject("properties")
        assertEquals(5, input.getJSONObject("operation").getJSONArray("oneOf").length())
    }

    @Test
    fun `连接只请求原生确认 不接收凭据 不提前允许截图`() = runBlocking {
        val fake = Fake()
        val bridge = fake.bridge()
        val target = JSONObject().put("host", "desktop.example").put("port", 5901).put("auth", "macAccount")
        val forbidden = JSONObject(target.toString()).put("password", "not-passed-through")
        val failure = runCatching { bridge.execute(call("connect", forbidden)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertFalse(failure!!.message.orEmpty().contains("not-passed-through"))
        assertTrue(fake.requested.isEmpty())

        assertEquals("awaitingApproval", bridge.execute(call("connect", target)).state())
        assertEquals(
            listOf(first to AgentVncTarget("desktop.example", 5901, AgentVncAuthentication.MAC_ACCOUNT)),
            fake.requested,
        )
        assertEquals("notRequested", bridge.execute(call("status", threadId = second)).state())
        assertTrue(runCatching { bridge.execute(call("screenshot")) }.isFailure)
        assertTrue(runCatching { bridge.execute(input(JSONObject().put("action", "key").put("keysym", 65293))) }.isFailure)

        fake.states[first] = AgentVncStatus.Failed("private-detail")
        val result = bridge.execute(call("status"))
        assertEquals("failed", result.state())
        assertFalse(result.toString().contains("private-detail"))
    }

    @Test
    fun `SSH 路由仍保留显式目标和连接请求`() = runBlocking {
        val fake = Fake()
        val args = JSONObject().put("host", "127.0.0.1").put("port", 5901)
            .put("sshEnvironmentId", "ssh:linux")
        assertEquals("awaitingApproval", fake.bridge().execute(call("connect", args)).state())
        assertEquals(
            listOf(first to AgentVncTarget("127.0.0.1", 5901, AgentVncAuthentication.AUTO, AgentVncRoute.Ssh("ssh:linux"))),
            fake.requested,
        )
    }

    @Test
    fun `画面与所有输入按可信会话路由 不能借用另一会话的截图`() = runBlocking {
        val fake = Fake().apply {
            states[first] = AgentVncStatus.Connected(geometry)
            states[second] = AgentVncStatus.Connected(geometry)
        }
        val bridge = fake.bridge()
        val screenshot = bridge.execute(call("screenshot")).getJSONArray("contentItems")
        val observation = JSONObject(screenshot.getJSONObject(0).getString("text"))
        assertEquals(geometry.id, observation.getString("geometryId"))
        assertEquals(geometry.width, observation.getInt("width"))
        assertEquals(geometry.height, observation.getInt("height"))
        assertEquals("normalizedContent", observation.getString("coordinateSpace"))
        assertEquals("inputImage", screenshot.getJSONObject(1).getString("type"))
        assertEquals("data:image/png;base64,AA==", screenshot.getJSONObject(1).getString("imageUrl"))

        assertTrue(runCatching { bridge.execute(input(pointer("tap").put("button", "right"), second)) }.isFailure)
        bridge.execute(input(pointer("tap").put("button", "right")))
        bridge.execute(input(pointer("drag").put("toX", 0.8).put("toY", 0.1).put("durationMs", 300)))
        bridge.execute(input(pointer("scroll").put("steps", -2)))
        bridge.execute(input(JSONObject().put("action", "key").put("keysym", 65293)))
        bridge.execute(input(JSONObject().put("action", "text").put("text", "你好")))
        val point = AgentVncPoint(0.25f, 0.5f)
        assertEquals(
            listOf(
                AgentVncInput.Tap(geometry.id, point, AgentVncButton.RIGHT),
                AgentVncInput.Drag(geometry.id, point, AgentVncPoint(0.8f, 0.1f), 300),
                AgentVncInput.Scroll(geometry.id, point, -2),
                AgentVncInput.Key(65293),
                AgentVncInput.Text("你好"),
            ).map { first to it },
            fake.inputs,
        )
    }

    @Test
    fun `断开时作废尚未返回的截图`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val fake = Fake().apply { states[first] = AgentVncStatus.Connected(geometry) }
        val bridge = fake.bridge {
            started.complete(Unit)
            finish.await()
            frame
        }
        val pending = async { runCatching { bridge.execute(call("screenshot")) } }
        started.await()
        assertEquals("notRequested", bridge.execute(call("disconnect")).state())
        finish.complete(Unit)
        assertTrue(pending.await().isFailure)
        assertEquals(listOf(first), fake.closed)
    }

    private class Fake {
        val states = mutableMapOf<AgentViewportThreadId, AgentVncStatus>()
        val requested = mutableListOf<Pair<AgentViewportThreadId, AgentVncTarget>>()
        val inputs = mutableListOf<Pair<AgentViewportThreadId, AgentVncInput>>()
        val closed = mutableListOf<AgentViewportThreadId>()

        fun bridge(capture: suspend (AgentViewportThreadId) -> VncDisplayToolBridge.Frame = { frame }) =
            VncDisplayToolBridge(
                requestConnection = { thread, target ->
                    requested += thread to target
                    AgentVncStatus.AwaitingApproval.also { states[thread] = it }
                },
                connectionStatus = { states[it] ?: AgentVncStatus.NotRequested },
                capture = {
                    require(states[it] is AgentVncStatus.Connected)
                    capture(it)
                },
                sendInput = { thread, input ->
                    require(states[thread] is AgentVncStatus.Connected)
                    inputs += thread to input
                },
                closeConnection = {
                    closed += it
                    states.remove(it)
                },
            )
    }

    private fun call(
        tool: String,
        args: JSONObject = JSONObject(),
        threadId: AgentViewportThreadId = first,
    ): JSONObject = JSONObject().put("namespace", "vnc_display").put("tool", tool)
        .put("threadId", threadId.value).put("arguments", args)

    private fun input(operation: JSONObject, threadId: AgentViewportThreadId = first) =
        call("input", JSONObject().put("operation", operation), threadId)

    private fun pointer(action: String) = JSONObject().put("action", action)
        .put("geometryId", geometry.id).put("x", 0.25).put("y", 0.5)

    private fun JSONObject.state() = JSONObject(getJSONArray("contentItems")
        .getJSONObject(0).getString("text")).getString("state")

    companion object {
        private val first = AgentViewportThreadId("thread-a")
        private val second = AgentViewportThreadId("thread-b")
        private val geometry = AgentVncGeometry("observation-a", 1200, 800)
        private val frame = VncDisplayToolBridge.Frame(geometry, "data:image/png;base64,AA==")
    }
}
