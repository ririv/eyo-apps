package com.ririv.infinity.webui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NativeConversationActivityTest {
    @Test
    fun `冷连接只读取选中会话的元数据`() = runTest {
        val requests = mutableListOf<JSONObject>()
        val activities = mutableListOf<NativeThreadActivity>()
        val feed = NativeConversationActivity(NativeAppServerClient { payload ->
            val request = JSONObject(payload)
            requests += request
            reply(request, JSONObject().put("thread", thread("a", "notLoaded")))
        }, { throw it })
        backgroundScope.launch { feed.follow("a").collect { activities += it } }
        runCurrent()

        assertEquals(listOf("ext/client/attach", "thread/read"), requests.map { it.getString("method") })
        assertEquals("a", requests.last().getJSONObject("params").getString("threadId"))
        assertFalse(requests.last().getJSONObject("params").has("includeTurns"))
        assertEquals(listOf(NativeThreadActivity.NOT_LOADED), activities)
    }

    @Test
    fun `迟到的初始读取不能覆盖通知也不能丢一次完整的运行转换`() = runTest {
        val readStatus = CompletableDeferred<String>()
        val activities = mutableListOf<NativeThreadActivity>()
        val feed = NativeConversationActivity(NativeAppServerClient { payload ->
            val request = JSONObject(payload)
            val result = if (request.getString("method") == "thread/read") {
                JSONObject().put("thread", thread("a", readStatus.await()))
            } else JSONObject()
            reply(request, result)
        }, { throw it })
        backgroundScope.launch { feed.follow("a").collect { activities += it } }
        runCurrent()

        feed.observe(notification("b", "systemError"))
        feed.observe(notification("a", "active"))
        feed.observe(notification("a", "idle"))
        readStatus.complete("active")
        runCurrent()
        assertEquals(listOf(NativeThreadActivity.ACTIVE, NativeThreadActivity.IDLE), activities)
    }

    @Test
    fun `切换后不再投递旧会话通知 读失败也可由新通知恢复`() = runTest {
        val oldThread = mutableListOf<NativeThreadActivity>()
        val newThread = mutableListOf<NativeThreadActivity>()
        val failures = mutableListOf<Exception>()
        val feed = NativeConversationActivity(NativeAppServerClient { payload ->
            val request = JSONObject(payload)
            if (request.getString("method") == "thread/read") {
                error("测试读取失败")
            }
            reply(request, JSONObject())
        }, { failures += it })
        val previous = backgroundScope.launch { feed.follow("a").collect { oldThread += it } }
        runCurrent()
        previous.cancel()
        backgroundScope.launch { feed.follow("b").collect { newThread += it } }
        runCurrent()

        feed.observe(notification("a", "active"))
        feed.observe(notification("b", "active"))
        runCurrent()

        assertEquals(listOf(NativeThreadActivity.UNAVAILABLE), oldThread)
        assertEquals(listOf(NativeThreadActivity.UNAVAILABLE, NativeThreadActivity.ACTIVE), newThread)
        assertEquals(2, failures.size)
    }

    private fun thread(id: String, status: String) =
        JSONObject().put("id", id).put("status", JSONObject().put("type", status))

    private fun notification(id: String, status: String) = JSONObject()
        .put("method", "thread/status/changed")
        .put("params", JSONObject().put("threadId", id).put("status", JSONObject().put("type", status)))

    private fun reply(request: JSONObject, result: JSONObject) =
        JSONObject().put("id", request.getString("id")).put("result", result).toString()
}
