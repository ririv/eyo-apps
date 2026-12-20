package com.ririv.infinity.webui.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadReadParamsTest {
    @Test
    fun includesThreadIdAndOmitsOptionalFlagWhenNotSpecified() {
        val payload = ThreadReadParams("thread-1").toJson()
        assertEquals("thread-1", payload.getString("threadId"))
        assertFalse(payload.has("includeTurns"))
    }

    @Test
    fun serializesBothExplicitBooleanValues() {
        val metadataOnly = ThreadReadParams("thread-1", includeTurns = false).toJson()
        assertTrue(metadataOnly.has("includeTurns"))
        assertFalse(metadataOnly.getBoolean("includeTurns"))
        assertTrue(ThreadReadParams("thread-1", includeTurns = true).toJson().getBoolean("includeTurns"))
    }
}
