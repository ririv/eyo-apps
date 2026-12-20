package com.ririv.infinity.webui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngineClientEventsAndroidTest {
    @Test
    fun androidJsonPreservesRequestIdentityWithoutAWebPage() {
        val completedTools = mutableListOf<Long>()
        val unavailableReplies = mutableListOf<JSONObject>()
        val events = EngineClientEvents({}, { event ->
            if (event.optString("method") != "item/tool/call" || event.optString("id") != "1") {
                false
            } else if (event.get("id") is Number) {
                completedTools += event.getLong("id")
                true
            } else {
                false
            }
        }) { unavailableReplies += JSONObject(it) }

        events.dispatch("""{"id":1,"method":"item/tool/call"}""")
        events.dispatch("""{"id":"1","method":"item/tool/call"}""")
        events.dispatch("""{"id":2,"method":"item/fileChange/requestApproval"}""")

        assertEquals(listOf(1L), completedTools)
        val reply = unavailableReplies.single()
        assertTrue(reply.get("id") is String)
        assertEquals("1", reply.getString("id"))
        assertFalse(reply.getJSONObject("result").getBoolean("success"))

        val requests = PendingServerRequests()
        requests.onEngineMessage(JSONObject("""{"id":2147483648,"method":"item/tool/call"}"""))
        requests.onEngineMessage(JSONObject("""{"id":"2147483648","method":"item/tool/call"}"""))
        requests.onPageMessage(JSONObject("""{"id":"2147483648","result":{}}"""))
        val remaining = JSONObject(requests.abandon().single())
        assertEquals(2147483648L, remaining.get("id"))
    }
}
