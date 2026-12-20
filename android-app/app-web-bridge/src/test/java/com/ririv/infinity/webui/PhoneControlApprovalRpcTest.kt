package com.ririv.infinity.webui

import com.ririv.infinity.phonecontrol.PhoneControlApproval
import com.ririv.infinity.phonecontrol.PhoneControlDecision
import com.ririv.infinity.phonecontrol.PhoneControlPrompt
import com.ririv.infinity.phonecontrol.PhoneControlToolCall
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlApprovalRpcTest {
    @Test
    fun `答复转交给手机控制宿主并消费原待办`() = runTest {
        val changes = mutableListOf<String>()
        val approval = PhoneControlApproval(changes::add)
        val decision = async(start = CoroutineStart.UNDISPATCHED) {
            approval.request(PhoneControlToolCall("thread", "turn"), PhoneControlPrompt.Adb)
        }
        val method = "i-platform/phoneControl/approval"
        val original = checkNotNull(approval.read("thread"))
        val params = JSONObject().put("type", "decide").put("threadId", "thread")
            .put("requestId", original.getString("requestId")).put("decision", "accept")
        val response = JSONObject(PhoneControlApprovalRpc(approval).handle(method, params, 3)!!)
        assertTrue(response.has("result"))
        assertEquals(PhoneControlDecision.ACCEPT, decision.await())
        assertEquals(null, approval.read("thread"))
        assertEquals(listOf("thread", "thread"), changes)
    }
}
