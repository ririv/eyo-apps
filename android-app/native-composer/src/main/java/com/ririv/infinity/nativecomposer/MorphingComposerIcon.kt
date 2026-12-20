package com.ririv.infinity.nativecomposer

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

private const val ContourSampleCount = 64

internal enum class ComposerPrimaryGlyph(private val outline: String) {
    // 与 Web ComposerActionIcon 保持同一轮廓：从顶部开始，顺时针闭合。
    SEND("M12 3.74Q12.52 3.74 12.89 4.11l7 7a1.25 1.25 0 1 1-1.77 1.77l-4.87-4.86V19a1.25 1.25 0 0 1-2.5 0V8.02L5.88 12.88a1.25 1.25 0 1 1-1.77-1.77l7-7Q11.48 3.74 12 3.74Z"),
    STOP("M12 5.9h4.1a2 2 0 0 1 2 2v8.2a2 2 0 0 1-2 2H7.9a2 2 0 0 1-2-2V7.9a2 2 0 0 1 2-2Z"),
    CONTINUE("M12 6.06 20.33 10.79a1.4 1.4 0 0 1 0 2.42l-12.5 7.1a2.15 2.15 0 0 1-3.23-1.86V5.55a2.15 2.15 0 0 1 3.23-1.86Z");

    internal val samples: List<Offset> by lazy {
        val measure = PathMeasure().apply {
            setPath(PathParser().parsePathString(outline).toPath(), forceClosed = true)
        }
        List(ContourSampleCount) { measure.getPosition(measure.length * it / ContourSampleCount) }
    }

    companion object {
        fun fromSymbol(symbol: String?): ComposerPrimaryGlyph? =
            when (symbol) {
                "send" -> SEND
                "stop" -> STOP
                "play" -> CONTINUE
                else -> null
            }
    }
}

private data class ContourTransition(val from: List<Offset>, val to: List<Offset>) {
    fun point(index: Int, progress: Float): Offset =
        from[index] + (to[index] - from[index]) * progress
}

@Composable
internal fun MorphingComposerIcon(glyph: ComposerPrimaryGlyph, color: Color, modifier: Modifier) {
    val path = remember { Path() }
    var contour by remember { mutableStateOf(ContourTransition(glyph.samples, glyph.samples)) }
    var progress by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(glyph) {
        val next = glyph.samples
        val current = contour
        if (current.to === next) return@LaunchedEffect
        // 快速切换从当前轮廓接着播，不跳回上一个图标。
        val fraction = progress
        contour = ContourTransition(List(ContourSampleCount) { current.point(it, fraction) }, next)
        progress = 0f
        animate(0f, 1f, animationSpec = spring(dampingRatio = 1f, stiffness = 1500f)) { value, _ ->
            progress = value
        }
    }
    Canvas(modifier) {
        val current = contour
        val fraction = progress
        path.rewind()
        val first = current.point(0, fraction)
        path.moveTo(first.x, first.y)
        for (index in 1 until ContourSampleCount) {
            val point = current.point(index, fraction)
            path.lineTo(point.x, point.y)
        }
        path.close()
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(path, color)
        }
    }
}
