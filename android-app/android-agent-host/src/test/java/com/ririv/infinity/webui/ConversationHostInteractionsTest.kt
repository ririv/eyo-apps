package com.ririv.infinity.webui

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationHostInteractionsTest {
    @Test
    fun `在原有待办快照之后追加同一线程的 Android 待办且不重复查找`() {
        val readThreads = mutableListOf<String>()
        val interactions = ConversationHostInteractions { thread ->
            readThreads += thread
            if (thread == "one") listOf(JSONObject().put("kind", "phoneControlApproval")) else emptyList()
        }
        val request = JSONObject().put("params", JSONObject().put("threadIds", JSONArray(listOf("one", "two", "one"))))
        val old = JSONObject().put("kind", "executionApproval")
        val response = JSONObject().put("id", 1).put("result", JSONObject().put("requests", JSONArray())
            .put("hostRequests", JSONArray().put(old)))
        val pending = JSONObject(interactions.append(request, response.toString()))
            .getJSONObject("result").getJSONArray("hostRequests")
        assertEquals(listOf("one", "two"), readThreads)
        assertEquals(listOf("executionApproval", "phoneControlApproval"),
            List(pending.length()) { pending.getJSONObject(it).getString("kind") })
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `宿主待办变更只让对应会话重新查询且不关心卡片类型`() = runTest {
        val events = NativeConversationEvents()
        val target = mutableListOf<JSONObject>()
        val other = mutableListOf<JSONObject>()
        backgroundScope.launch { events.follow("one").collect { target.add(it) } }
        backgroundScope.launch { events.follow("two").collect { other.add(it) } }
        runCurrent()
        repeat(2) { // 待办出现和结束都使用同一条通知。
            events.observe(JSONObject().put("method", ConversationHostInteractions.CHANGED_METHOD)
                .put("params", JSONObject().put("threadId", "one")))
        }
        runCurrent()
        assertEquals(2, target.count(NativeConversationEvents::changesPendingInteractions))
        assertEquals(emptyList<JSONObject>(), other)
    }
}
