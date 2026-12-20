package com.ririv.infinity.agentpointer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PassiveOverlayAlphaTest {
    @Test
    fun aSingleWindowKeepsTheExistingVisualOpacity() {
        assertEquals(0.55f, primaryScreenPassiveAlpha(0.8f), 0.001f)
    }

    @Test
    fun aLowerSystemLimitLeavesRoomForRounding() {
        assertTrue(primaryScreenPassiveAlpha(0.5f) < 0.5f)
        assertEquals(0f, primaryScreenPassiveAlpha(0f), 0f)
    }
}
