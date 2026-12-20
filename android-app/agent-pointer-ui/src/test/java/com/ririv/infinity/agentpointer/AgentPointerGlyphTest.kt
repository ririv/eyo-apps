package com.ririv.infinity.agentpointer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentPointerGlyphTest {
    @Test
    fun haloFadesAroundTheDotWithoutChangingItsCenter() {
        val glyph = AgentPointerGlyph()
        val opaque = render(glyph, opacity = 1f)
        val preview = render(glyph, opacity = 0.55f)

        assertEquals(0xFFE883AB.toInt(), opaque.getPixel(40, 40))
        assertEquals(140, preview.alphaAt(40))
        assertTrue(preview.alphaAt(51) > preview.alphaAt(56))
        assertTrue(preview.alphaAt(56) > 0)
        assertEquals(0, preview.alphaAt(60))
    }

    @Test
    fun dotAndHaloShareScaleAndFade() {
        val glyph = AgentPointerGlyph()
        val full = render(glyph, opacity = 1f)
        val fading = render(glyph, opacity = 0.25f)
        val smaller = render(glyph, opacity = 1f, scale = 0.75f)

        assertEquals(64, fading.alphaAt(40))
        assertTrue(fading.alphaAt(51) in 1 until full.alphaAt(51))
        assertTrue(full.alphaAt(56) > 0)
        assertEquals(0, smaller.alphaAt(56))
    }

    private fun render(glyph: AgentPointerGlyph, opacity: Float, scale: Float = 1f): Bitmap =
        Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).also { bitmap ->
            glyph.draw(Canvas(bitmap), PointerPoint(40f, 40f), scale, opacity)
        }

    private fun Bitmap.alphaAt(x: Int): Int = Color.alpha(getPixel(x, 40))
}
