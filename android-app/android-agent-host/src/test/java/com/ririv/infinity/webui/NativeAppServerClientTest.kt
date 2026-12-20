package com.ririv.infinity.webui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NativeAppServerClientTest {
    @Test
    fun `浮窗会话请求按宿主最近开聊排序并保留返回顺序`() = runTest {
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            assertEquals("thread/list", request.getString("method"))
            val params = request.getJSONObject("params")
            assertEquals("recency_at", params.getString("sortKey"))
            assertEquals("desc", params.getString("sortDirection"))
            assertEquals(true, params.getBoolean("useStateDbOnly"))
            assertFalse(params.getBoolean("archived"))
            val data = JSONArray()
            for (id in listOf("older-created-but-recently-active", "newer-created")) {
                data.put(JSONObject().put("id", id).put("status", JSONObject().put("type", "idle")))
            }
            response(request, JSONObject().put("data", data))
        }
        assertEquals(
            listOf("older-created-but-recently-active", "newer-created"),
            client.listRecentThreads().map { it.id },
        )
    }

    @Test
    fun `会话列表使用标准活动标记并合并宿主和服务端待办`() = runTest {
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            val result = when (request.getString("method")) {
                "thread/list" -> JSONObject().put("data", JSONArray().put(
                    JSONObject().put("id", "approval").put("status", JSONObject().put("type", "active")
                        .put("activeFlags", JSONArray().put("waitingOnApproval"))),
                ).put(JSONObject().put("id", "running").put("status", JSONObject().put("type", "active")
                    .put("activeFlags", JSONArray()))))
                ConversationHostInteractions.RESTORE_METHOD -> {
                    val params = request.getJSONObject("params").getJSONArray("threadIds")
                    assertEquals(listOf("approval", "interaction"), List(params.length(), params::getString))
                    val serverRequest = JSONObject().put("id", 42).put("method", "item/tool/requestUserInput")
                        .put("params", JSONObject().put("threadId", "approval"))
                    JSONObject()
                        .put("requests", JSONArray().put(serverRequest))
                        .put("hostRequests", JSONArray().put(JSONObject().put("threadId", "interaction")))
                }
                else -> error("收到意外请求")
            }
            response(request, result)
        }
        assertEquals(listOf(true, false), client.listRecentThreads().map { it.waitingForUser })
        assertEquals(setOf("approval", "interaction"), client.pendingThreadIds(listOf("approval", "interaction")))
    }

    @Test
    fun `加载列表翻页 读取子会话父关系和后台终端存在性`() = runTest {
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            val params = request.getJSONObject("params")
            val result = when (request.getString("method")) {
                "thread/loaded/list" -> {
                    val first = params.isNull("cursor")
                    if (!first) assertEquals("page-2", params.getString("cursor"))
                    JSONObject().put("data", JSONArray().put(if (first) "root" else "child"))
                        .put("nextCursor", if (first) "page-2" else JSONObject.NULL)
                }
                "thread/read" -> {
                    assertEquals("child", params.getString("threadId"))
                    assertFalse(params.getBoolean("includeTurns"))
                    JSONObject().put("thread", JSONObject().put("id", "child").put("parentThreadId", "root")
                        .put("status", JSONObject().put("type", "idle")))
                }
                "thread/backgroundTerminals/list" -> {
                    assertEquals(1, params.getInt("limit"))
                    val data = JSONArray()
                    if (params.getString("threadId") == "child") data.put(JSONObject())
                    JSONObject().put("data", data)
                }
                else -> error("收到意外请求")
            }
            response(request, result)
        }
        assertEquals(setOf("root", "child"), client.loadedThreadIds())
        assertEquals("root", client.readThread("child").parentThreadId)
        assertEquals(true, client.hasBackgroundTerminal("child"))
        assertEquals(false, client.hasBackgroundTerminal("root"))
    }

    @Test
    fun `列表只接收会影响汇总的活动 不转发正文和普通工具流`() = runTest {
        val events = NativeConversationEvents()
        val subscribed = CompletableDeferred<Unit>()
        val updates = async { events.followOverview { subscribed.complete(Unit) }.take(3).toList() }
        subscribed.await()
        fun event(method: String, itemType: String, kind: String = "") =
            JSONObject().put("method", method).put("params", JSONObject().put("threadId", "child")
                .put("item", JSONObject().put("type", itemType).put("kind", kind)))
        events.observe(event("item/agentMessage/delta", "agentMessage"))
        events.observe(event("item/completed", "mcpToolCall"))
        events.observe(event("item/completed", "subAgentActivity", "started"))
        events.observe(event("item/completed", "commandExecution"))
        events.observe(event("thread/closed", ""))
        assertEquals(listOf("subAgentActivity", "commandExecution", ""), updates.await().map {
            it.getJSONObject("params").getJSONObject("item").getString("type")
        })
    }

    @Test
    fun `空闲线程开始一轮 运行线程加队列 不覆盖已有环境`() = runTest {
        val calls = mutableListOf<JSONObject>()
        var status = "idle"
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            calls += request
            val result = if (request.getString("method") == "thread/read")
                JSONObject().put("thread", JSONObject().put("id", "s").put("status", JSONObject().put("type", status)))
            else JSONObject()
            response(request, result)
        }
        client.submitText("s", "原始正文")
        status = "active"
        client.submitText("s", "排队正文")
        assertEquals(listOf("thread/read", "turn/start", "thread/read", "thread/queue/add"), calls.map { it.getString("method") })
        val start = calls[1].getJSONObject("params")
        assertFalse(start.has("environments"))
        assertFalse(start.has("approvalPolicy"))
        assertFalse(start.has("model"))
        assertEquals("原始正文", start.getJSONArray("input").getJSONObject(0).getString("text"))
    }

    @Test
    fun `监听已打开的会话收到命令审批 快照恢复为同一种待办`() = runTest {
        val original = JSONObject().put("id", 42).put("method", "item/commandExecution/requestApproval")
            .put("params", JSONObject().put("threadId", "s"))
        val events = NativeConversationEvents()
        val client = NativeAppServerClient { raw ->
            response(JSONObject(raw), JSONObject().put("requests", JSONArray().put(original))
                .put("hostRequests", JSONArray()))
        }
        val subscribed = CompletableDeferred<Unit>()
        val update = async {
            events.follow("s") { subscribed.complete(Unit) }
                .first { NativeConversationEvents.changesPendingInteractions(it) }
        }
        subscribed.await()
        events.observe(original)
        val request = client.pending("s").single() as NativeAppServerClient.Request
        assertEquals(update.await().get("id"), request.id)
        assertEquals(ServerInteractionKind.COMMAND_APPROVAL, request.kind)
    }

    @Test
    fun `审批回执保留上游 ID类型和显式决定`() = runTest {
        val calls = mutableListOf<JSONObject>()
        val original = JSONObject().put("id", 42).put("method", "item/commandExecution/requestApproval")
            .put("params", JSONObject().put("threadId", "s"))
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            calls += request
            if (request.has("method")) response(request, JSONObject().put("requests", JSONArray().put(original))
                .put("hostRequests", JSONArray())) else ""
        }
        val request = client.pending("s").single() as NativeAppServerClient.Request
        client.answer("s", request, JSONObject().put("decision", "decline"))
        assertEquals(42, calls.last().get("id"))
        assertEquals("decline", calls.last().getJSONObject("result").getString("decision"))
    }

    @Test
    fun `先恢复宿主待办而且不依赖卡片类型 宿主结束后保留普通审批`() = runTest {
        val host = JSONObject().put("kind", "newCard").put("threadId", "s").put("requestId", "42")
            .put("payload", JSONObject().put("example", true))
        val server = JSONObject().put("id", 42).put("method", "item/commandExecution/requestApproval")
            .put("params", JSONObject().put("threadId", "s"))
        var hosts = JSONArray().put(host)
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            assertEquals(listOf("s"), request.getJSONObject("params").getJSONArray("threadIds").let { listOf(it.getString(0)) })
            response(request, JSONObject().put("hostRequests", hosts).put("requests", JSONArray().put(server)))
        }
        val pending = client.pending("s")
        assertEquals("newCard", (pending.first() as NativeAppServerClient.HostRequest).kind)
        assertEquals(2, pending.map { it.key }.distinct().size)
        hosts = JSONArray()
        assertEquals(42, (client.pending("s").single() as NativeAppServerClient.Request).id)
    }

    @Test
    fun `执行环境审批向宿主提交原会话和请求的决定`() = runTest {
        val calls = mutableListOf<JSONObject>()
        val client = NativeAppServerClient { raw ->
            val request = JSONObject(raw)
            calls += request
            response(request, JSONObject())
        }
        client.answerExecutionApproval("thread", NativeAppServerClient.HostRequest(
            "request", "executionApproval", JSONObject(),
        ), JSONObject().put("type", "bind"))
        val call = calls.single()
        assertEquals("ext/executionEnvironment/approval", call.getString("method"))
        val params = call.getJSONObject("params")
        assertEquals("decide", params.getString("type"))
        assertEquals("thread", params.getString("threadId"))
        assertEquals("request", params.getString("requestId"))
        assertEquals("bind", params.getJSONObject("decision").getString("type"))
    }

    private fun response(request: JSONObject, result: JSONObject) =
        JSONObject().put("id", request.getString("id")).put("result", result).toString()
}
