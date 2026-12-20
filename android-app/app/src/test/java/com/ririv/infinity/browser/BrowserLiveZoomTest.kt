package com.ririv.infinity.browser

import androidx.compose.ui.unit.IntRect
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.BrowserViewportZoomDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLiveZoomTest {
    @Test
    fun bothDirectionsUseTheSamePathAndKeepEveryFrameInsideTheSystemWindow() {
        val small = IntRect(405, 12, 1175, 1574)
        val full = IntRect(0, 140, 1280, 2744)
        val expand = BrowserLiveZoom(small, full, BrowserViewportZoomDirection.EXPAND)
        val restore = BrowserLiveZoom(full, small, BrowserViewportZoomDirection.RESTORE)
        assertEquals(IntRect(0, 12, 1280, 2744), expand.envelope)
        assertEquals(expand.envelope, restore.envelope)
        for (step in 0..8) {
            val fraction = step / 8f
            val frame = expand.visualFrame(fraction)
            assertEquals(frame, restore.visualFrame(1f - fraction))
            assertEquals(expand.windowedFraction(fraction), restore.windowedFraction(1f - fraction), 0f)
            assertEquals(frame, frame.intersect(expand.envelope))
        }
        assertEquals(small, expand.visualFrame(0f))
        assertEquals(full, expand.visualFrame(1f))
        assertTrue(expand.visualFrame(.75f).right >= expand.visualFrame(.25f).right)
    }

    @Test
    fun minimizationConvergesOnTheHeaderAnchorAndRevealsChat() {
        val header = IntRect(1035, 152, 1155, 272)
        val full = IntRect(0, 140, 1280, 2744)
        val small = IntRect(450, 312, 1176, 1475)
        listOf(
            BrowserLiveZoom(full, header, BrowserViewportZoomDirection.MINIMIZE_FULLSCREEN),
            BrowserLiveZoom(small, header, BrowserViewportZoomDirection.MINIMIZE_WINDOW),
        ).forEach { zoom ->
            assertTrue(zoom.minimizes)
            assertEquals(zoom.from, zoom.visualFrame(0f))
            assertEquals(header, zoom.visualFrame(1f))
            assertEquals(1f, zoom.visualAlpha(0f), 0f)
            assertEquals(.75f, zoom.visualAlpha(.5f), 0f)
            assertEquals(0f, zoom.visualAlpha(1f), 0f)
            for (step in 0..8) {
                val frame = zoom.visualFrame(step / 8f)
                assertEquals(frame, frame.intersect(zoom.envelope))
            }
        }
    }

    @Test
    fun previewExpansionKeepsTheWindowedShapeAndInterpolatesActualBounds() {
        val preview = IntRect(600, 308, 1144, 648)
        val interactive = IntRect(472, 308, 1176, 748)
        val zoom = BrowserLiveZoom(preview, interactive, BrowserViewportZoomDirection.EXPAND_PREVIEW)
        assertEquals(AgentViewportLayout.WINDOWED, zoom.direction.source)
        assertEquals(AgentViewportLayout.WINDOWED, zoom.direction.target)
        assertEquals(preview, zoom.visualFrame(0f))
        assertEquals(IntRect(536, 308, 1160, 698), zoom.visualFrame(.5f))
        assertEquals(interactive, zoom.visualFrame(1f))
        for (step in 0..8) {
            val fraction = step / 8f
            assertEquals(1f, zoom.windowedFraction(fraction), 0f)
            assertEquals(1f, zoom.visualAlpha(fraction), 0f)
        }
    }
}
