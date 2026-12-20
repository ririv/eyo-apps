package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Fits the measured content into the available preview space without stretching it. */
internal fun fitAgentPreview(content: IntSize, limit: IntSize): IntSize {
    require(content.width > 0 && content.height > 0) { "副屏内容尺寸必须为正数" }
    require(limit.width > 0 && limit.height > 0) { "副屏预览边界必须为正数" }
    val scale = minOf(1.0, limit.width.toDouble() / content.width, limit.height.toDouble() / content.height)
    return IntSize(
        (content.width * scale).roundToInt().coerceAtLeast(1),
        (content.height * scale).roundToInt().coerceAtLeast(1),
    )
}
