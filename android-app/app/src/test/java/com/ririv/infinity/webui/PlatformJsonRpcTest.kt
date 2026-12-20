package com.ririv.infinity.webui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PlatformJsonRpcTest {
    @Test
    fun `响应保留请求标识与结果`() {
        val response = JSONObject(createResponse(17, JSONObject().put("ready", true)))

        assertEquals("2.0", response.getString("jsonrpc"))
        assertEquals(17, response.getInt("id"))
        assertEquals(true, response.getJSONObject("result").getBoolean("ready"))
    }

    @Test
    fun `通知不产生响应`() {
        assertEquals("", createResponse(null))
        assertEquals("", createErrorResponse(null, -32602, "invalid"))
    }
}
