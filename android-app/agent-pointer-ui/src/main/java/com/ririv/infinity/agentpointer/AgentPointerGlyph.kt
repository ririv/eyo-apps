package com.ririv.infinity.agentpointer

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.roundToInt

/** Draws the dot and its halo in dp; the caller owns coordinates and clipping. */
internal class AgentPointerGlyph {
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PINK }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = HALO_RADIUS - DOT_RADIUS
        // 只画圆点外的渐变环，副屏的半透明圆心不会被光晕叠亮。
        shader = RadialGradient(
            0f,
            0f,
            HALO_RADIUS,
            intArrayOf(pinkAtAlpha(112), pinkAtAlpha(112), pinkAtAlpha(42), pinkAtAlpha(0)),
            floatArrayOf(0f, DOT_RADIUS / HALO_RADIUS, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    fun draw(canvas: Canvas, point: PointerPoint, pixelsPerDp: Float, opacity: Float) {
        val restore = canvas.save()
        canvas.translate(point.x, point.y)
        canvas.scale(pixelsPerDp, pixelsPerDp)
        val alpha = (255 * opacity).roundToInt()
        halo.alpha = alpha
        dot.alpha = alpha
        canvas.drawCircle(0f, 0f, (DOT_RADIUS + HALO_RADIUS) / 2f, halo)
        canvas.drawCircle(0f, 0f, DOT_RADIUS, dot)
        canvas.restoreToCount(restore)
    }

    private companion object {
        const val DOT_RADIUS = 9f
        const val HALO_RADIUS = 19f
        const val PINK = 0xFFE883AB.toInt()

        fun pinkAtAlpha(alpha: Int) = (PINK and 0x00FFFFFF) or (alpha shl 24)
    }
}
