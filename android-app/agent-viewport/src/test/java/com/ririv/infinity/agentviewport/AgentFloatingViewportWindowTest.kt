package com.ririv.infinity.agentviewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentFloatingViewportWindowTest {
    private val safeArea = IntRect(12, 32, 372, 752)
    private val sizing = AgentWindowSizing(safeArea, IntSize(280, 460), minimumWidth = 128, interactionWidth = 200)

    @Test
    fun dragStaysInsideSafeAreaAndDoesNotResizeWindow() {
        val bounds = sizing.bounds(AgentWindowSize.Default)
        val initial = AgentWindowPosition()
        assertEquals(IntSize(259, 426), bounds.size)
        assertEquals(IntOffset(113, 32), bounds.offset(initial))
        assertEquals(IntOffset(12, 326), bounds.offset(bounds.move(initial, Offset(-500f, 500f))))
    }

    @Test
    fun draggingCornerScalesBothAxesAndKeepsOppositeCornerWhenThereIsRoom() {
        val frame = IntRect(30, 50, 310, 510)
        val placement = sizing.resize(frame, AgentWindowCorner.BOTTOM_RIGHT, Offset(-140f, -230f))
        val bounds = sizing.bounds(placement.size)
        assertEquals(IntSize(140, 230), bounds.size)
        assertEquals(frame.topLeft, bounds.offset(placement.position))
        assertEquals(AgentWindowAccess.PREVIEW_ONLY, sizing.access(bounds.size.width))

        val resized = IntRect(bounds.offset(placement.position), bounds.size)
        val restored = sizing.bounds(sizing.resize(resized, AgentWindowCorner.BOTTOM_RIGHT, Offset(140f, 230f)).size)
        assertEquals(frame.size, restored.size)
        assertEquals(AgentWindowAccess.INTERACTIVE, sizing.access(restored.size.width))
    }

    @Test
    fun resizeFitsSafeAreaAndInteractionStartsAtThreshold() {
        val frame = IntRect(110, 302, 370, 729)
        val expanded = sizing.resize(frame, AgentWindowCorner.BOTTOM_RIGHT, Offset(600f, 600f))
        val expandedBounds = sizing.bounds(expanded.size)
        val expandedFrame = IntRect(expandedBounds.offset(expanded.position), expandedBounds.size)
        assertEquals(safeArea.left, expandedFrame.left)
        assertEquals(safeArea.right, expandedFrame.right)
        assertEquals(safeArea.bottom, expandedFrame.bottom)
        assertEquals(591, expandedFrame.height)
        val minimum = sizing.bounds(sizing.resize(frame, AgentWindowCorner.BOTTOM_RIGHT, Offset(-900f, -900f)).size)
        assertEquals(IntSize(128, 210), minimum.size)
        assertEquals(AgentWindowAccess.PREVIEW_ONLY, sizing.access(199))
        assertEquals(AgentWindowAccess.INTERACTIVE, sizing.access(200))
    }

    @Test
    fun allFourCornersShrinkTowardTheOppositeCorner() {
        val frame = IntRect(40, 75, 320, 535)
        for (corner in AgentWindowCorner.entries) {
            val placement = sizing.resize(frame, corner, Offset(-corner.xSign * 140f, -corner.ySign * 230f))
            val bounds = sizing.bounds(placement.size)
            val result = IntRect(bounds.offset(placement.position), bounds.size)
            assertEquals(IntSize(140, 230), result.size)
            assertEquals(frame.left, if (corner.xSign > 0) result.left else result.right - frame.width)
            assertEquals(frame.top, if (corner.ySign > 0) result.top else result.bottom - frame.height)
        }
    }

    @Test
    fun defaultWindowIsInteractiveWhenTheHostHasEnoughRoom() {
        val narrow = AgentWindowSizing(IntRect(0, 0, 260, 600), IntSize(280, 460), 128, 200)
        val width = narrow.bounds(AgentWindowSize.Default).size.width
        assertEquals(200, width)
        assertEquals(AgentWindowAccess.INTERACTIVE, narrow.access(width))
    }

    @Test
    fun phoneShapedCanvasFillsTheWindowAcrossCornerResizes() {
        val canvas = IntSize(1280, 2744)
        val limits = IntRect(42, 308, 1238, 2702)
        val android = AgentWindowSizing(limits, canvas, minimumWidth = 448, interactionWidth = 700)
        val initial = android.bounds(AgentWindowSize.Default).size
        assertEquals(AgentWindowAccess.INTERACTIVE, android.access(initial.width))
        val frame = IntRect(IntOffset(240, 580), initial)

        fun assertMatchesCanvas(size: IntSize) {
            val fit = minOf(size.width.toDouble() / canvas.width, size.height.toDouble() / canvas.height)
            assertEquals(size.width.toDouble(), canvas.width * fit, 1.5)
            assertEquals(size.height.toDouble(), canvas.height * fit, 1.5)
        }

        assertMatchesCanvas(initial)
        for (corner in AgentWindowCorner.entries) {
            val placement = android.resize(frame, corner, Offset(-corner.xSign * 92f, -corner.ySign * 196f))
            val resized = android.bounds(placement.size)
            assertMatchesCanvas(resized.size)
            assertTrue(resized.size.width < initial.width)
            val result = IntRect(resized.offset(placement.position), resized.size)
            assertEquals(if (corner.xSign > 0) frame.left else frame.right,
                if (corner.xSign > 0) result.left else result.right)
            assertEquals(if (corner.ySign > 0) frame.top else frame.bottom,
                if (corner.ySign > 0) result.top else result.bottom)
        }
    }

    @Test
    fun landscapeCanvasDoesNotUseThePortraitReference() {
        val canvas = IntSize(2400, 1200)
        val android = AgentWindowSizing(IntRect(0, 0, 2600, 1000), canvas, 448, 700)
        val window = android.bounds(AgentWindowSize.Default).size
        assertEquals(IntSize(1320, 660), window)
    }

    @Test
    fun desktopBrowserFitsLandscapeCanvasInPortraitHostAndAllowsInteractionAtSmallerWidth() {
        val desktop = AgentWindowSizing(safeArea, IntSize(1280, 800), minimumWidth = 128, interactionWidth = 160)
        val initial = desktop.bounds(AgentWindowSize.Default)
        assertEquals(IntSize(259, 162), initial.size)
        val frame = IntRect(initial.offset(AgentWindowPosition()), initial.size)
        val resized = desktop.resize(frame, AgentWindowCorner.BOTTOM_RIGHT, Offset(-99f, -61.875f))
        val size = desktop.bounds(resized.size).size
        assertEquals(IntSize(160, 100), size)
        assertEquals(AgentWindowAccess.INTERACTIVE, desktop.access(size.width))
        assertEquals(AgentWindowAccess.PREVIEW_ONLY, desktop.access(159))
    }

    @Test
    fun tappingPreviewExpandsBeyondThresholdAndKeepsTheCenter() {
        val desktop = AgentWindowSizing(safeArea, IntSize(1280, 800), 128, 160)
        val preview = IntRect(100, 160, 259, 260)
        val enlarged = desktop.expandPreview(preview, extraWidth = 40)
        val bounds = desktop.bounds(enlarged.size)
        assertEquals(IntSize(200, 125), bounds.size)
        val center = IntRect(bounds.offset(enlarged.position), bounds.size).center
        assertTrue(kotlin.math.abs(preview.center.x - center.x) <= 1)
        assertTrue(kotlin.math.abs(preview.center.y - center.y) <= 1)
        assertEquals(AgentWindowAccess.INTERACTIVE, desktop.access(bounds.size.width))
    }

    @Test
    fun previewCanReachInteractiveSizeEvenInAHostNarrowerThanTheNormalThreshold() {
        val narrow = AgentWindowSizing(IntRect(0, 0, 150, 220), IntSize(1280, 800), 128, 160)
        val larger = narrow.expandPreview(IntRect(11, 32, 139, 112), extraWidth = 40)
        val size = narrow.bounds(larger.size).size
        assertEquals(IntSize(150, 94), size)
        assertEquals(AgentWindowAccess.INTERACTIVE, narrow.access(size.width))
    }

    @Test
    fun outsideCornersAcceptDiagonalDragsButLeaveChatScrollingAlone() {
        val corner = AgentWindowCorner.TOP_RIGHT
        val target = corner.hitRect(IntSize(280, 460), inside = 40, outside = 12)
        assertTrue(target.containsPoint(Offset(287f, -6f)))
        assertFalse(target.containsPoint(Offset(150f, -6f)))
        assertTrue(corner.acceptsOuterDrag(Offset(15f, -35f)))
        assertTrue(corner.acceptsOuterDrag(Offset(-30f, 45f)))
        assertFalse(corner.acceptsOuterDrag(Offset(4f, -70f)))
        assertFalse(corner.acceptsOuterDrag(Offset(70f, -4f)))
    }
}
