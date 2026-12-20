package com.ririv.infinity.webui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EngineClientEventsTest {
    @Test
    fun `没有页面时仍执行原生工具并更新原生状态`() {
        val observed = mutableListOf<String>()
        val invoked = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        val events = EngineClientEvents(
            observeNotification = { observed += it.getString("method") },
            handleNativeEvent = {
                if (it.getString("method") != "item/tool/call") false else {
                    invoked += it.getString("id")
                    true
                }
            },
            rejectUnattendedRequest = { rejected += it },
        )

        events.dispatch("""{"method":"item/tool/call","id":"native"}""")
        events.dispatch("""{"method":"turn/completed"}""")

        assertEquals(listOf("native"), invoked)
        assertEquals(listOf("turn/completed"), observed)
        assertEquals(emptyList<String>(), rejected)
    }

    @Test
    fun `审批请求只交给当前客户端 解决通知同时更新原生观察者`() {
        val observed = mutableListOf<String>()
        val firstClient = mutableListOf<String>()
        val secondClient = mutableListOf<String>()
        val events = EngineClientEvents(
            observeNotification = { observed += it.getString("method") },
            handleNativeEvent = { it.getString("method") == "item/tool/call" },
            rejectUnattendedRequest = { error("此流程不应代答请求") },
        )
        val approval = """{"id":12,"method":"item/commandExecution/requestApproval"}"""
        // 无客户端时，可恢复审批仍留在 Rust；转交给已有客户端的是原始载荷。
        events.dispatch(approval)
        val first = events.bindClient { payload, _ -> firstClient += payload }
        events.dispatch(approval)
        events.dispatch("""{"id":"native","method":"item/tool/call"}""")
        first.close()
        events.bindClient { payload, _ -> secondClient += payload }
        first.close()
        val resolved = """{"method":"serverRequest/resolved","params":{"requestId":12}}"""
        events.dispatch(resolved)

        assertEquals(listOf(approval), firstClient)
        assertEquals(listOf(resolved), secondClient)
        assertEquals(listOf("serverRequest/resolved"), observed)
    }

    @Test
    fun `没有客户端的非恢复请求返回明确失败且不会在重连后重放`() {
        val rejected = mutableListOf<JSONObject>()
        val received = mutableListOf<String>()
        val events = EngineClientEvents({}, { false }) { rejected += JSONObject(it) }
        events.dispatch("""{"id":21,"method":"item/tool/call"}""")
        events.dispatch("""{"id":"login","method":"account/chatgptAuthTokens/refresh"}""")
        events.bindClient { payload, _ -> received += payload }
        val next = """{"method":"turn/started"}"""
        events.dispatch(next)

        assertEquals(2, rejected.size)
        assertEquals(21, rejected[0].getInt("id"))
        assertFalse(rejected[0].getJSONObject("result").getBoolean("success"))
        assertEquals("login", rejected[1].getString("id"))
        assertEquals(-32000, rejected[1].getJSONObject("error").getInt("code"))
        assertEquals(listOf(next), received)
    }
}
