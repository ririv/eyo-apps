package com.ririv.infinity.agentviewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

internal sealed interface AgentViewportDrop {
    data object Free : AgentViewportDrop
    data object Fullscreen : AgentViewportDrop
    data class Header(val frame: IntRect) : AgentViewportDrop
}

internal data class AgentViewportDrag(val start: Offset, val position: Offset, val target: AgentViewportDrop)

internal fun viewportNotchCenter(frame: IntRect, hitSize: Int): IntOffset =
    IntOffset(frame.center.x, frame.top + minOf(hitSize, frame.height) / 2)

internal class AgentViewportSnap(
    val safeFrame: IntRect,
    topBandPx: Int,
) {
    private val topBand = minOf(topBandPx, safeFrame.height / 3)

    fun target(point: Offset, header: IntRect?): AgentViewportDrop = when {
        header != null && point.x >= header.left && point.x < header.right &&
            point.y >= header.top && point.y < header.bottom -> AgentViewportDrop.Header(header)
        point.y <= safeFrame.top + topBand -> AgentViewportDrop.Fullscreen
        else -> AgentViewportDrop.Free
    }

    fun clampHandle(point: Offset, hitSizePx: Int): IntOffset = clampCenter(point, IntSize(hitSizePx, hitSizePx))

    private fun clampCenter(point: Offset, size: IntSize): IntOffset {
        val xInset = minOf(size.width / 2, safeFrame.width / 2)
        val yInset = minOf(size.height / 2, safeFrame.height / 2)
        return IntOffset(
            point.x.roundToInt().coerceIn(safeFrame.left + xInset, safeFrame.right - xInset),
            point.y.roundToInt().coerceIn(safeFrame.top + yInset, safeFrame.bottom - yInset),
        )
    }

    fun dragGhostCenter(point: Offset, gripFaceCenter: IntOffset, faceSize: IntSize, ghostSize: IntSize): IntOffset? {
        val halfWidth = faceSize.width / 2f
        val halfHeight = faceSize.height / 2f
        if (point.x >= gripFaceCenter.x - halfWidth && point.x < gripFaceCenter.x + halfWidth &&
            point.y >= gripFaceCenter.y - halfHeight && point.y < gripFaceCenter.y + halfHeight) return null
        return clampCenter(point, ghostSize)
    }

    fun preview(target: AgentViewportDrop, fullscreenFrame: IntRect): IntRect? = when (target) {
        AgentViewportDrop.Free -> null
        AgentViewportDrop.Fullscreen -> fullscreenFrame
        is AgentViewportDrop.Header -> target.frame
    }
}
