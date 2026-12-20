package com.ririv.infinity.virtualdisplay

import org.junit.Assert.*
import org.junit.Test

class DisplayContentLayoutTest {
    @Test fun fullscreenCanvasFillsTheAreaAboveNavigationAndKeepsItsScaleInSmallWindow() {
        val full = DisplayContentLayout(1280, 2744, 1280, 2744)
        val small = DisplayContentLayout(full.contentWidth, full.contentHeight, 320, 700)
        assertEquals(full.contentWidth, small.contentWidth)
        assertEquals(full.contentHeight, small.contentHeight)
        assertEquals(0.25f, small.scale, 0.0001f)
        assertEquals(1f, full.scale, 0f)
        assertEquals(0f, full.top, 0f)
        assertEquals(0f, full.left, 0f)
        assertEquals(7f, small.top, 0f)
        assertEquals(0f, small.left, 0f)
        assertEquals(AndroidDisplayPoint(0.5f, 0.5f), small.contentPoint(160f, 350f))
    }

    @Test fun portraitContentFitsWithoutStretchAndMarginsAreNotInteractive() {
        val layout = DisplayContentLayout(400, 800, 800, 400)
        assertEquals(300f, layout.left, 0f)
        assertEquals(0f, layout.top, 0f)
        assertEquals(AndroidDisplayPoint(0.5f, 0.5f), layout.contentPoint(400f, 200f))
        assertNull(layout.contentPoint(299f, 200f))
        assertNull(layout.contentPoint(501f, 200f))
        assertEquals(AndroidDisplayPoint(0f, 0f), layout.contentPoint(300f, 0f))
        assertEquals(AndroidDisplayPoint(1f, 1f), layout.contentPoint(500f, 400f))
    }

    @Test fun landscapeContentFitsVerticallyAndIgnoresTopAndBottomMargins() {
        val layout = DisplayContentLayout(800, 400, 400, 800)
        assertEquals(0f, layout.left, 0f)
        assertEquals(300f, layout.top, 0f)
        assertNull(layout.contentPoint(200f, 299f))
        assertNull(layout.contentPoint(200f, 501f))
        assertEquals(AndroidDisplayPoint(0.5f, 0.5f), layout.contentPoint(200f, 400f))
    }

    @Test fun agentCoordinatesRemainContentRelativeAtEveryPreviewSize() {
        for ((width, height) in listOf(1280 to 2744, 640 to 1400, 320 to 700, 800 to 600)) {
            val layout = DisplayContentLayout(1280, 2744, width, height)
            val point = requireNotNull(layout.contentPoint(layout.left + layout.width / 2, layout.top + layout.height / 2))
            assertEquals(0.5f, point.x, 0.0001f)
            assertEquals(0.5f, point.y, 0.0001f)
        }
    }

    @Test fun pointerProjectionUsesTheSameLetterboxAsTouch() {
        for ((width, height) in listOf(1280 to 2744, 320 to 700, 800 to 600, 400 to 900)) {
            val layout = DisplayContentLayout(1280, 2744, width, height)
            val pixel = layout.previewPoint(0.25f, 0.75f)
            val touch = requireNotNull(layout.contentPoint(pixel.x, pixel.y))
            assertEquals(0.25f, touch.x, 0.0001f)
            assertEquals(0.75f, touch.y, 0.0001f)
        }
    }

    @Test fun oldGeometryIsRejectedEvenWhenResolutionChangesBackToTheSameSize() {
        val info = AndroidDisplayInfo(8, 1280, 2800)
        val previous = AndroidDisplayGeometry("first-layout", info)
        val restored = AndroidDisplayGeometry("restored-layout", info)
        restored.requireCurrent("restored-layout")
        assertThrows(IllegalStateException::class.java) { restored.requireCurrent(previous.id) }
    }
}
