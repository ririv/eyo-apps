package com.ririv.infinity.agentviewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlin.math.abs

internal sealed interface AgentWindowSize {
    data object Default : AgentWindowSize
    data class FractionOfHost(val value: Float) : AgentWindowSize {
        init { require(value in 0f..1f) }
    }
}

internal enum class AgentWindowAccess { INTERACTIVE, PREVIEW_ONLY }

enum class AgentWindowCorner(internal val xSign: Int, internal val ySign: Int) {
    TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1);

    fun hitRect(size: IntSize, inside: Int, outside: Int): IntRect {
        val width = minOf(inside, size.width / 2)
        val height = minOf(inside, size.height / 2)
        return IntRect(
            if (xSign < 0) -outside else size.width - width,
            if (ySign < 0) -outside else size.height - height,
            if (xSign < 0) width else size.width + outside,
            if (ySign < 0) height else size.height + outside,
        )
    }

    fun acceptsOuterDrag(delta: Offset): Boolean {
        val x = delta.x * xSign
        val y = delta.y * ySign
        return x * y > 0f && minOf(abs(x), abs(y)) >= maxOf(abs(x), abs(y)) * .35f
    }
}

internal fun IntRect.containsPoint(pos: Offset): Boolean =
    pos.x >= left && pos.x < right && pos.y >= top && pos.y < bottom

internal data class AgentWindowPlacement(
    val position: AgentWindowPosition = AgentWindowPosition(),
    val size: AgentWindowSize = AgentWindowSize.Default,
)

internal sealed interface AgentWindowGesture {
    data class Move(val drag: AgentViewportDrag) : AgentWindowGesture
    data class Resize(
        val corner: AgentWindowCorner,
        val startFrame: IntRect,
        val start: Offset,
        val current: Offset,
    ) : AgentWindowGesture
}

/** Fits one fixed-aspect canvas into the host without changing the content's coordinate space. */
internal class AgentWindowSizing(
    private val safeArea: IntRect,
    private val reference: IntSize,
    private val minimumWidth: Int,
    private val interactionWidth: Int,
) {
    private fun fit(width: Float, height: Float) = minOf(width / reference.width, height / reference.height)
    private val hostScale = fit(safeArea.width.toFloat(), safeArea.height.toFloat())
    private val minScale = minOf(hostScale, minimumWidth.toFloat() / reference.width)
    private val usableInteractionWidth = minOf(interactionWidth, (reference.width * hostScale).roundToInt())
    private val defaultMinScale = minOf(hostScale, maxOf(minimumWidth, interactionWidth).toFloat() / reference.width)
    private val defaultScale = minOf(1f, fit(safeArea.width * .72f, safeArea.height * .66f))
        .coerceIn(defaultMinScale, hostScale)

    fun bounds(size: AgentWindowSize): AgentWindowBounds {
        val scale = when (size) {
            AgentWindowSize.Default -> defaultScale
            is AgentWindowSize.FractionOfHost -> (size.value * hostScale).coerceIn(minScale, hostScale)
        }
        val width = (reference.width * scale).roundToInt().coerceIn(0, safeArea.width)
        val height = (reference.height * scale).roundToInt().coerceIn(0, safeArea.height)
        return AgentWindowBounds(
            IntSize(width, height), safeArea.topLeft, IntSize(safeArea.width - width, safeArea.height - height),
        )
    }

    fun access(width: Int): AgentWindowAccess =
        if (width < usableInteractionWidth) AgentWindowAccess.PREVIEW_ONLY else AgentWindowAccess.INTERACTIVE

    fun expandPreview(frame: IntRect, extraWidth: Int): AgentWindowPlacement {
        check(hostScale > 0f) { "副屏没有可用的缩放区域" }
        // 点按后的宽度超过可操作门槛，临界位置也能看出变化；中心尽量留在原处。
        val target = (interactionWidth + extraWidth).toFloat() / reference.width
        val size = AgentWindowSize.FractionOfHost(target.coerceIn(minScale, hostScale) / hostScale)
        val expanded = bounds(size)
        val left = (frame.left + frame.right - expanded.size.width) / 2f
        val top = (frame.top + frame.bottom - expanded.size.height) / 2f
        return AgentWindowPlacement(expanded.positionAt(Offset(left, top)), size)
    }

    fun resize(frame: IntRect, corner: AgentWindowCorner, delta: Offset): AgentWindowPlacement {
        // 将角把手位移投影到长宽比对角线上，横拖和竖拖都只改变同一个缩放比例。
        val w = reference.width.toFloat()
        val h = reference.height.toFloat()
        val scaleDelta = (delta.x * corner.xSign * w + delta.y * corner.ySign * h) / (w * w + h * h)
        return placementAt(frame, corner, frame.width / w + scaleDelta)
    }

    fun step(frame: IntRect, direction: Int): AgentWindowPlacement =
        placementAt(frame, AgentWindowCorner.BOTTOM_RIGHT, frame.width.toFloat() / reference.width + direction * .12f)

    private fun placementAt(frame: IntRect, corner: AgentWindowCorner, scale: Float): AgentWindowPlacement {
        check(hostScale > 0f) { "副屏没有可用的缩放区域" }
        val size = AgentWindowSize.FractionOfHost(scale.coerceIn(minScale, hostScale) / hostScale)
        val bounds = bounds(size)
        val left = if (corner.xSign < 0) frame.right - bounds.size.width else frame.left
        val top = if (corner.ySign < 0) frame.bottom - bounds.size.height else frame.top
        return AgentWindowPlacement(bounds.positionAt(Offset(left.toFloat(), top.toFloat())), size)
    }
}
