package com.ririv.infinity.displaypane

import android.graphics.Canvas
import android.util.Size
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DisplayPaneFrameTest {
    @Test
    fun placesLandscapeAndPortraitInsideTheRequestedBoundsWithoutUpscaling() {
        val preview = DisplayPaneFrameSize.FitWithin(Size(616, 896))
        assertEquals(Size(616, 385), preview.resolve(Size(4480, 2800)))
        assertEquals(Size(418, 896), preview.resolve(Size(1280, 2744)))
        assertEquals(Size(64, 80), preview.resolve(Size(64, 80)))
        assertEquals(Size(4480, 2800), DisplayPaneFrameSize.Original.resolve(Size(4480, 2800)))
    }

    @Test
    fun capturesIntoASmallCanvasWithoutChangingTheViewLayout() {
        var drawSize: Size? = null
        val view = object : View(RuntimeEnvironment.getApplication()) {
            override fun onDraw(canvas: Canvas) { drawSize = Size(canvas.width, canvas.height) }
        }
        view.layout(0, 0, 4480, 2800)
        val frame = requireNotNull(NativeSurfaceSnapshotter.captureCanvas(
            view, DisplayPaneFrameSize.FitWithin(Size(616, 896)),
        ))
        try {
            assertEquals(Size(616, 385), drawSize)
            assertEquals(Size(4480, 2800), frame.sourceSize)
            assertEquals(frame.sourceSize, Size(view.width, view.height))
        } finally {
            frame.bitmap.recycle()
        }
    }
}
