package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentPreviewGeometryTest {
    private val limit = IntSize(176, 256)

    @Test
    fun portraitAndLandscapeUseTheSameBoundsWithoutChangingTheirRatios() {
        assertEquals(IntSize(144, 256), fitAgentPreview(IntSize(1080, 1920), limit))
        assertEquals(IntSize(176, 99), fitAgentPreview(IntSize(1920, 1080), limit))
        assertEquals(IntSize(176, 176), fitAgentPreview(IntSize(900, 900), limit))
    }

    @Test
    fun resolutionChangesAtTheSameAspectRatioDoNotMoveTheFrame() {
        val first = fitAgentPreview(IntSize(1080, 1920), limit)
        assertEquals(first, fitAgentPreview(IntSize(720, 1280), limit))
    }

    @Test
    fun constrainedSpaceKeepsTheWholeFrameAndDoesNotEnlargeSmallContent() {
        assertEquals(IntSize(100, 56), fitAgentPreview(IntSize(1920, 1080), IntSize(100, 180)))
        assertEquals(IntSize(90, 160), fitAgentPreview(IntSize(90, 160), limit))
    }
}
