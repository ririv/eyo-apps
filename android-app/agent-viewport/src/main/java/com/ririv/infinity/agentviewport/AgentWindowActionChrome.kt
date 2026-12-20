package com.ririv.infinity.agentviewport

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

internal val WindowActionCollapsedWidth = 34.dp
internal val WindowActionCollapsedHeight = 16.dp
internal val WindowActionExpandedHeight = 30.dp

internal enum class WindowActionRow(val buttonCount: Int) {
    STANDARD(3),
    WITH_PRIMARY_HANDOFF(4),
}

internal enum class WindowActionTint(val color: Color) {
    CLOSE(Color(0xFFFF6059)),
    MINIMIZE(Color(0xFFFFBD44)),
    RESIZE(Color(0xFF2ACB60)),
}

internal fun WindowActionGeometry.faceCenterX(index: Int, progress: Float, density: Float): Float {
    val collapsedSpacing = minOf(10f * density, collapsedFaceWidth / 3f)
    val collapsedCenter = collapsedFaceWidth / 2f + (index.coerceAtMost(2) - 1) * collapsedSpacing
    val expandedCenter = hitFrame.width.toFloat() / row.buttonCount * (index + .5f) - faceInset
    return androidx.compose.ui.util.lerp(collapsedCenter, expandedCenter, progress)
}

/** 从当帧胶囊的绘制宽度取进度，圆点与底板使用同一份几何。 */
internal class FrostedCapsuleDrawable(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val forwardGlyph = Path().apply {
        moveTo(-1f, .78f)
        cubicTo(-.94f, .06f, -.60f, -.32f, .20f, -.32f)
        lineTo(.95f, -.32f)
        moveTo(.35f, -.92f)
        lineTo(.95f, -.32f)
        lineTo(.35f, .28f)
    }
    var layout = AgentViewportLayout.WINDOWED
        set(value) {
            if (field != value) {
                field = value
                invalidateSelf()
            }
        }
    var geometry: WindowActionGeometry? = null
        set(value) {
            if (field != value) {
                field = value
                invalidateSelf()
            }
        }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
    }

    override fun draw(canvas: Canvas) {
        val geometry = geometry ?: return
        val radius = rect.height() / 2f
        paint.style = Paint.Style.FILL
        paint.color = 0x8C171B24.toInt()
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = 0x52FFFFFF
        rect.inset(.5f, .5f)
        canvas.drawRoundRect(rect, radius - .5f, radius - .5f, paint)
        rect.inset(-.5f, -.5f)

        val end = geometry.expandedFaceWidth.toFloat()
        val start = geometry.collapsedFaceWidth.toFloat()
        val progress = if (end > start) ((rect.width() - start) / (end - start)).coerceIn(0f, 1f) else 0f
        for (tint in WindowActionTint.entries) {
            val x = rect.left + geometry.faceCenterX(tint.ordinal, progress, density)
            val y = rect.centerY()
            paint.style = Paint.Style.FILL
            paint.color = tint.color.toArgb()
            canvas.drawCircle(x, y, lerp(3.dp, 11.dp, progress).value * density, paint)
            if (progress > .35f) drawGlyph(canvas, x, y, tint, progress)
        }
        if (geometry.row == WindowActionRow.WITH_PRIMARY_HANDOFF && progress > .35f) {
            val x = rect.left + geometry.faceCenterX(geometry.row.buttonCount - 1, progress, density)
            drawPrimaryHandoff(canvas, x, rect.centerY(), progress)
        }
    }

    private fun drawPrimaryHandoff(canvas: Canvas, x: Float, y: Float, progress: Float) {
        // 只在展开时淡入，不往收起状态添加第四色点。
        val alpha = ((progress - .35f) / .65f).coerceIn(0f, 1f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF75B7FF.toInt()
        paint.alpha = (255 * alpha).toInt()
        canvas.drawCircle(x, y, lerp(3.dp, 11.dp, progress).value * density, paint)

        val span = lerp(2.dp, 5.dp, progress).value * density
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF151517.toInt()
        paint.alpha = (255 * alpha).toInt()
        paint.strokeWidth = density * 1.35f / span
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val saved = canvas.save()
        canvas.translate(x, y)
        canvas.scale(span, span)
        canvas.drawPath(forwardGlyph, paint)
        canvas.restoreToCount(saved)
    }

    private fun drawGlyph(canvas: Canvas, x: Float, y: Float, tint: WindowActionTint, progress: Float) {
        paint.color = 0xFF151517.toInt()
        paint.alpha = (255 * ((progress - .35f) / .65f).coerceIn(0f, 1f)).toInt()
        paint.strokeWidth = density * 1.35f
        paint.strokeCap = Paint.Cap.ROUND
        val span = lerp(2.dp, 4.dp, progress).value * density
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            canvas.drawLine(x + x1 * span, y + y1 * span, x + x2 * span, y + y2 * span, paint)
        when (tint) {
            WindowActionTint.CLOSE -> {
                line(-.7f, -.7f, .7f, .7f)
                line(.7f, -.7f, -.7f, .7f)
            }
            WindowActionTint.MINIMIZE -> line(-.8f, 0f, .8f, 0f)
            WindowActionTint.RESIZE -> {
                if (layout == AgentViewportLayout.FULLSCREEN) drawRestore(::line)
                else for (dx in listOf(-1f, 1f)) for (dy in listOf(-1f, 1f)) {
                    line(dx * .35f, dy, dx, dy)
                    line(dx, dy, dx, dy * .35f)
                }
            }
        }
    }

    private fun drawRestore(line: (Float, Float, Float, Float) -> Unit) {
        for (side in listOf(-1f, 1f)) {
            line(-side, side, -.25f * side, .25f * side)
            line(-.25f * side, .25f * side, -.25f * side, .7f * side)
            line(-.25f * side, .25f * side, -.7f * side, .25f * side)
        }
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, bounds.height() / 2f)
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
