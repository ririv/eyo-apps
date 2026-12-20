package com.ririv.infinity.runtimeprovider.app

import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderSessionId
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderCaller
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeProviderDisplayManagerTest {
    @Test
    fun sessionCanOnlyBeClosedByItsCaller() {
        val owner = RuntimeProviderCaller(1001)
        val other = RuntimeProviderCaller(1002)
        val manager = RuntimeProviderDisplayManager(
            channelProvider = RuntimeProviderWaylandChannelProvider { _, _ -> error("不应打开通道") },
            launchProcess = { _, _ -> error("不应启动进程") },
        )
        val opened = manager.open(owner, RuntimeProviderRequest.DisplayOpen("thread-a"))
            as RuntimeProviderCallResult.Success
        val sessionId = RuntimeProviderSessionId(JSONObject(opened.resultJson).getString("sessionId"))

        val denied = manager.close(other, RuntimeProviderRequest.DisplayClose(sessionId))
        assertTrue(denied is RuntimeProviderCallResult.Failure)
        assertEquals(
            RuntimeProviderCallResult.Success("{}"),
            manager.close(owner, RuntimeProviderRequest.DisplayClose(sessionId)),
        )
    }
}
