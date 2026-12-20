package com.ririv.infinity.agentviewport

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentTaskDockGeometryTest {
    @Test
    fun tighterSpacingIncreasesCapacityWithoutShrinkingButtons() {
        assertEquals(4, dockButtonCapacity(width = 230, button = 48, gap = 4, inset = 13))
        assertEquals(3, dockButtonCapacity(width = 229, button = 48, gap = 4, inset = 13))
    }

    @Test
    fun transientNameUsesTheGripCenterAndStaysInsideTheSafeFrame() {
        assertEquals(140, gripFaceLeft(center = 180, labelWidth = 80, left = 10, right = 370))
        assertEquals(10, gripFaceLeft(center = 34, labelWidth = 80, left = 10, right = 370))
        assertEquals(290, gripFaceLeft(center = 346, labelWidth = 80, left = 10, right = 370))
    }
}
