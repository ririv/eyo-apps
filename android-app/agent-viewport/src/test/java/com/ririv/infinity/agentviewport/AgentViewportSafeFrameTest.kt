package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentViewportSafeFrameTest {
    @Test fun fullscreenReservesTheBottomWithoutChangingTheOriginalTop() {
        val window = IntSize(1280, 2800)
        val safe = viewportSafeFrame(window, 0, 140, 0, 56)
        assertEquals(IntRect(0, 0, 1280, 2744), viewportFullscreenFrame(window, safe, AgentViewportPaneKind.ANDROID, 0, 0))
        assertEquals(IntRect(0, 140, 1280, 2744), viewportFullscreenFrame(window, safe, AgentViewportPaneKind.BROWSER, 0, 0))
        assertEquals(IntRect(0, 140, 1280, 2744), viewportFullscreenFrame(window, safe, AgentViewportPaneKind.WAYLAND, 0, 0))
    }

    @Test fun landscapeReservesTheCutoutAndSideNavigation() {
        assertEquals(IntRect(140, 0, 2716, 1280), viewportSafeFrame(IntSize(2800, 1280), 140, 0, 84, 0))
    }
}
