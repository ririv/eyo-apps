package com.ririv.infinity.floatingchat

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Draw only in the existing card gutter; never measure, intercept touch, or move content. */
internal fun Modifier.floatingCardScrollIndicator(state: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    val inset = 2.dp.toPx()
    val thumb = floatingCardScrollThumb(
        viewport = size.height - inset * 2,
        maxScroll = state.maxValue,
        scroll = state.value,
        minLength = 14.dp.toPx(),
    ) ?: return@drawWithContent
    val width = 2.dp.toPx()
    val gutter = 4.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width + gutter else -gutter - width
    drawRoundRect(
        color = color.copy(alpha = color.alpha * if (state.isScrollInProgress) 0.68f else 0.48f),
        topLeft = Offset(x, inset + thumb.offset),
        size = Size(width, thumb.length),
        cornerRadius = CornerRadius(width * 0.5f),
    )
}

internal data class FloatingCardScrollThumb(val offset: Float, val length: Float)

internal fun floatingCardScrollThumb(viewport: Float, maxScroll: Int, scroll: Int, minLength: Float): FloatingCardScrollThumb? {
    // ScrollState 在首次测量前没有有效范围，不能先显示一根虚假的滑块。
    if (viewport <= 0f || maxScroll <= 0 || maxScroll == Int.MAX_VALUE) return null
    val length = (viewport * (viewport / (viewport + maxScroll))).coerceIn(minLength.coerceAtMost(viewport), viewport)
    val progress = scroll.coerceIn(0, maxScroll).toFloat() / maxScroll
    return FloatingCardScrollThumb((viewport - length) * progress, length)
}
