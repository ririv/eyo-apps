package com.ririv.infinity.displaypane

import android.graphics.SurfaceTexture
import android.util.Size
import android.view.View.MeasureSpec
import android.view.TextureView
import com.ririv.infinity.virtualdisplay.AndroidVirtualDisplayManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36])
class RetainedDisplayOutputTest {
    @Test fun fixedPreviewKeepsTheTextureAtBufferSizeAcrossWindowChanges() {
        val canvas = Size(1280, 2744)
        val preview = FixedDisplayPreview(RuntimeEnvironment.getApplication(), canvas)
        for (frame in listOf(Size(768, 1260), canvas, Size(640, 1050))) {
            preview.measure(MeasureSpec.makeMeasureSpec(frame.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(frame.height, MeasureSpec.EXACTLY))
            preview.layout(0, 0, frame.width, frame.height)
            val texture = preview.texture
            assertEquals(canvas.width, texture.width)
            assertEquals(canvas.height, texture.height)
            assertEquals(texture.scaleX, texture.scaleY, 0f)
            assertEquals(frame.width / 2f, texture.translationX + texture.width * texture.scaleX / 2, .001f)
            assertEquals(frame.height / 2f, texture.translationY + texture.height * texture.scaleY / 2, .001f)
        }
    }

    @Test fun snapshotBeforeDisplayCreationCompletesReturnsUnavailableWithoutCrashing() {
        val context = RuntimeEnvironment.getApplication()
        val manager = AndroidVirtualDisplayManager(context)
        val output = RetainedDisplayOutput(manager)
        val preview = TextureView(context)
        output.bind(preview)
        val texture = SurfaceTexture(0)
        preview.surfaceTextureListener!!.onSurfaceTextureAvailable(texture, 1280, 2800)
        var called = false
        output.captureContent { bitmap -> called = true; assertNull(bitmap) }
        assertTrue(called)
        assertNull(manager.readyGeometry())
        output.release()
    }
}
