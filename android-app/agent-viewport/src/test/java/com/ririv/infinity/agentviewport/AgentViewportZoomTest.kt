package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentViewportZoomTest {
    private val window = IntRect(100, 80, 360, 520)
    private val fullscreen = IntRect(0, 30, 400, 800)

    @Test
    fun frameMovesAndResizesBetweenTheActualEndpoints() {
        assertEquals(window, viewportZoomFrame(window, fullscreen, 0f))
        assertEquals(IntRect(50, 55, 380, 660), viewportZoomFrame(window, fullscreen, .5f))
        assertEquals(fullscreen, viewportZoomFrame(window, fullscreen, 1f))
    }

    @Test
    fun renderingCoversTheMovingFrameWithOneScaleAndDoesNotExposeTheBackground() {
        assertEquals(.6f, viewportZoomContentScale(IntSize(400, 800), IntSize(240, 400)), .0001f)
        assertEquals(1.8f, viewportZoomContentScale(IntSize(200, 400), IntSize(300, 720)), .0001f)
    }

    @Test
    fun fullscreenSourceKeepsItsRightEdgeOnTheMovingFrameWhenTheAspectRatiosDiffer() {
        val root = IntOffset(19, 32)
        assertEquals(IntRect(119, 112, 379, 552), fullscreenCaptureRect(window, root))
        assertEquals(1f, viewportZoomContentScale(window.size, window.size), .0001f)
        var lastRight = window.right
        for (i in 0..20) {
            val moving = viewportZoomFrame(window, fullscreen, i / 20f)
            val offset = viewportZoomHorizontalOffset(window.size, moving.size, ViewportZoomAnchor.TOP_RIGHT)
            assertEquals(moving.right, moving.left + offset + window.width)
            assertTrue(moving.right in lastRight..fullscreen.right)
            assertTrue(moving.top >= fullscreen.top)
            lastRight = moving.right
        }
    }

    @Test
    fun androidCanvasScaleUsesTheSameFixedSourceAndInterpolatesFractionalPositions() {
        val canvas = IntRect(0, 0, 1280, 2744)
        val small = IntRect(441, 310, 1173, 1879)
        val start = viewportLiveScale(small, canvas, 0f)
        assertEquals(small.right.toFloat(), start.right, .001f)
        assertEquals(small.top.toFloat(), start.top, .001f)
        assertEquals(small.width.toFloat(), canvas.width * start.scale, .001f)
        val halfway = viewportLiveScale(small, canvas, .5f)
        assertEquals(1226.5f, halfway.right, .001f)
        assertEquals(155f, halfway.top, .001f)
        assertEquals(1006f, canvas.width * halfway.scale, .001f)
        assertEquals(ViewportLiveScale(1280f, 0f, 1f), viewportLiveScale(small, canvas, 1f))
    }

    @Test
    fun fullscreenRevealRequiresBothLateMotionAndATargetSizedOutputFrame() {
        val target = fullscreen.size
        assertFalse(canRevealFullscreenFrame(.55f, target, target))
        assertFalse(canRevealFullscreenFrame(.95f, target, window.size))
        assertFalse(canRevealFullscreenFrame(.95f, null, target))
        assertTrue(canRevealFullscreenFrame(.95f, target, target))
    }

}
