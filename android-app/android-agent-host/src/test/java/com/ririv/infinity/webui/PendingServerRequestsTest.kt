package com.ririv.infinity.webui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingServerRequestsTest {
    @Test
    fun `页面断开时各类可恢复审批和提问都不代答`() {
        val requests = PendingServerRequests()
        val cases = listOf(
            """{"id":"command","method":"item/commandExecution/requestApproval"}""",
            """{"id":"file","method":"item/fileChange/requestApproval"}""",
            """{"id":"permissions","method":"item/permissions/requestApproval"}""",
            """{"id":"input","method":"item/tool/requestUserInput"}""",
            """{"id":"mcp-form","method":"mcpServer/elicitation/request","params":{"mode":"form"}}""",
            """{"id":"mcp-url","method":"mcpServer/elicitation/request","params":{"mode":"url"}}""",
            """{"id":"mcp-openai-form","method":"mcpServer/elicitation/request","params":{"mode":"openai/form"}}""",
        )

        cases.forEach { requests.onEngineMessage(JSONObject(it)) }
        assertTrue(requests.abandon().isEmpty())

        // 页面已经断开时到达的新审批，也不会被 forwardRustEvent 的立即代答结束。
        requests.onEngineMessage(JSONObject(cases.first()))
        assertTrue(requests.abandon().isEmpty())
    }

    @Test
    fun `页面断开时未回复的动态工具调用按失败结果代答`() {
        val requests = PendingServerRequests()
        requests.onEngineMessage(JSONObject("""{"id":7,"method":"item/tool/call","params":{}}"""))

        val replies = requests.abandon().map(::JSONObject)

        assertEquals(1, replies.size)
        assertEquals(7, replies[0].getInt("id"))
        assertFalse(replies[0].getJSONObject("result").getBoolean("success"))
        assertTrue(requests.abandon().isEmpty())
    }

    @Test
    fun `其余请求返回错误，已回复的请求与通知不代答`() {
        val requests = PendingServerRequests()
        requests.onEngineMessage(JSONObject("""{"id":"a","method":"account/chatgptAuthTokens/refresh"}"""))
        requests.onEngineMessage(JSONObject("""{"id":8,"method":"item/tool/call"}"""))
        requests.onEngineMessage(JSONObject("""{"method":"turn/started","params":{"id":9}}"""))
        requests.onPageMessage(JSONObject("""{"id":8,"result":{}}"""))

        val replies = requests.abandon().map(::JSONObject)

        assertEquals(1, replies.size)
        assertEquals("a", replies[0].getString("id"))
        assertEquals(-32000, replies[0].getJSONObject("error").getInt("code"))
    }

    @Test
    fun `确认字符串 ID 不会清掉同字面的整数 ID`() {
        val requests = PendingServerRequests()
        requests.onEngineMessage(JSONObject("""{"id":8,"method":"item/tool/call"}"""))
        requests.onEngineMessage(JSONObject("""{"id":"8","method":"item/tool/call"}"""))
        requests.onPageMessage(JSONObject("""{"id":"8","result":{}}"""))

        val reply = JSONObject(requests.abandon().single())
        assertEquals(8L, (reply.get("id") as Number).toLong())
    }

    @Test
    fun `界面不支持的 MCP 请求在页面断开后仍返回错误`() {
        val requests = PendingServerRequests()
        requests.onEngineMessage(JSONObject("""{"id":"verification","method":"mcpServer/elicitation/request","params":{"mode":"openai/userVerification"}}"""))
        requests.onEngineMessage(JSONObject("""{"id":"unsupported-form","method":"mcpServer/elicitation/request","params":{"mode":"openaiForm"}}"""))

        val replies = requests.abandon().map(::JSONObject)

        assertEquals(setOf("verification", "unsupported-form"), replies.map { it.getString("id") }.toSet())
        assertTrue(replies.all { it.getJSONObject("error").getInt("code") == -32000 })
    }
}
