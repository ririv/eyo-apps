package com.ririv.infinity.agentviewport

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val AgentWindowShape = RoundedCornerShape(16.dp)

data class AgentViewportHeaderBubbleColors(val surface: Color, val glyph: Color)

data class AgentViewportWindowColors(
    val surface: Color,
    val foreground: Color,
    val headerBubble: AgentViewportHeaderBubbleColors,
    val androidNavigationSurface: Color,
) {
    internal val outline get() = foreground.copy(alpha = 0.16f)
}

/** 保留停靠比例，让宿主尺寸或安全区变化后小窗仍保持在可用区域内。 */
internal data class AgentWindowPosition(val x: Float = 1f, val y: Float = 0f)

internal data class AgentWindowBounds(
    val size: IntSize,
    val origin: IntOffset,
    val travel: IntSize,
) {
    fun offset(position: AgentWindowPosition) = origin + IntOffset(
        (position.x * travel.width).roundToInt(),
        (position.y * travel.height).roundToInt(),
    )

    fun move(position: AgentWindowPosition, delta: Offset) = AgentWindowPosition(
        if (travel.width > 0) (position.x + delta.x / travel.width).coerceIn(0f, 1f) else position.x,
        if (travel.height > 0) (position.y + delta.y / travel.height).coerceIn(0f, 1f) else position.y,
    )

    fun positionAt(topLeft: Offset) = move(
        AgentWindowPosition(0f, 0f),
        topLeft - Offset(origin.x.toFloat(), origin.y.toFloat()),
    )
}
