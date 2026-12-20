package com.ririv.infinity.webui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeTraceTest {
    @Test
    fun tracksOnlyTheBridgeAndTurnLifecycle() {
        assertTrue(BridgeTrace.tracks("turn/completed"))
        assertTrue(BridgeTrace.tracks("host/appServerBackgrounded"))
        assertTrue(BridgeTrace.tracks("host/appServerResumed"))
        assertTrue(BridgeTrace.tracks("host/appServerDisconnected"))
        assertFalse(BridgeTrace.tracks("item/agentMessage/delta"))
        assertFalse(BridgeTrace.tracks("item/tool/call"))
        assertFalse(BridgeTrace.tracks("turn/completed\n未受信任内容"))
    }
}
