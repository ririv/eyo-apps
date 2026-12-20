package com.ririv.infinity.agentviewport

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

const val ViewportZoomMillis = 240
val LiveViewportZoomEasing = CubicBezierEasing(.42f, 0f, .58f, 1f)

internal class AgentViewportZoom(
    val transition: Transition<AgentViewportLayout>,
    private val progress: State<Float>,
) {
    fun fullscreenFraction() = progress.value
}

@Composable
internal fun rememberAgentViewportZoom(layout: AgentViewportLayout, balancedEasing: Boolean): AgentViewportZoom {
    val transition = updateTransition(layout, label = "agent-viewport-zoom")
    val progress = transition.animateFloat(
        transitionSpec = { tween(ViewportZoomMillis, easing = if (balancedEasing) LiveViewportZoomEasing else FastOutSlowInEasing) },
        label = "agent-viewport-fullscreen-fraction",
    ) { if (it == AgentViewportLayout.FULLSCREEN) 1f else 0f }
    return AgentViewportZoom(transition, progress)
}

fun viewportZoomFrame(from: IntRect, to: IntRect, fraction: Float): IntRect {
    fun edge(start: Int, end: Int) = (start + (end - start) * fraction).roundToInt()
    return IntRect(
        edge(from.left, to.left), edge(from.top, to.top),
        edge(from.right, to.right), edge(from.bottom, to.bottom),
    )
}

internal fun viewportZoomContentScale(source: IntSize, visible: IntSize): Float =
    maxOf(visible.width.toFloat() / source.width, visible.height.toFloat() / source.height)

internal enum class ViewportZoomAnchor(val horizontal: Float) { TOP_CENTER(.5f), TOP_RIGHT(1f) }

internal fun viewportZoomHorizontalOffset(source: IntSize, visible: IntSize, anchor: ViewportZoomAnchor): Int =
    ((visible.width - source.width) * anchor.horizontal).toInt()

internal data class ViewportLiveScale(val right: Float, val top: Float, val scale: Float)

internal fun viewportLiveScale(window: IntRect, full: IntRect, fraction: Float): ViewportLiveScale = ViewportLiveScale(
    right = lerp(window.right.toFloat(), full.right.toFloat(), fraction),
    top = lerp(window.top.toFloat(), full.top.toFloat(), fraction),
    scale = lerp(window.width.toFloat() / full.width, 1f, fraction),
)

/** Applies position, scale and clip in one layer without laying out the live Android view on every frame. */
internal fun Modifier.agentViewportLiveZoomFrame(
    window: IntRect, full: IntRect, fraction: () -> Float, surface: Color, density: Density,
    trace: AgentViewportFrameTrace? = null,
): Modifier = zIndex(1f)
    .size(with(density) { full.width.toDp() }, with(density) { full.height.toDp() })
    .graphicsLayer {
        // 固定画布的平移、等比缩放和裁切共用同一帧进度。
        val progress = fraction()
        val geometry = viewportLiveScale(window, full, progress)
        if (trace != null) {
            val left = geometry.right - full.width * geometry.scale
            val bottom = geometry.top + full.height * geometry.scale
            val bounds = "$left,${geometry.top},${geometry.right},$bottom@${geometry.scale}"
            if (trace.layer != bounds) {
                trace.layer = bounds
                trace.record("layer", "p=$progress bounds=$bounds")
            }
        }
        transformOrigin = TransformOrigin(1f, 0f)
        translationX = geometry.right - full.width
        translationY = geometry.top
        scaleX = geometry.scale
        scaleY = geometry.scale
        shape = RoundedCornerShape(AgentBubbleCornerRadius * ((1f - progress) / geometry.scale))
        clip = true
    }
    .background(surface)
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/** Keeps the small window's Pane measured at its normal resolution at every visual size. */
internal fun Modifier.agentViewportWindowContent(source: IntSize, visible: IntSize): Modifier =
    layout { measurable, _ ->
        val content = measurable.measure(Constraints.fixed(source.width, source.height))
        layout(visible.width, visible.height) {
            if (source.width > 0 && source.height > 0 && visible.width > 0 && visible.height > 0) {
                val scale = viewportZoomContentScale(source, visible)
                content.placeWithLayer((visible.width - content.width) / 2, (visible.height - content.height) / 2) {
                    scaleX = scale
                    scaleY = scale
                }
            }
        }
    }

/** Resizes only the viewport frame; the hosted View keeps its original constraints until the endpoint. */
internal fun Modifier.agentViewportZoomFrame(
    source: IntRect,
    from: IntRect,
    to: IntRect,
    fraction: () -> Float,
    surface: Color,
    fromCorner: Dp = AgentBubbleCornerRadius,
    toCorner: Dp = 0.dp,
    anchor: ViewportZoomAnchor = ViewportZoomAnchor.TOP_CENTER,
): Modifier = zIndex(1f)
    .absoluteOffset { viewportZoomFrame(from, to, fraction()).topLeft }
    .graphicsLayer {
        shape = RoundedCornerShape(fromCorner + (toCorner - fromCorner) * fraction())
        clip = true
    }
    .background(surface)
    .layout { measurable, _ ->
        val content = measurable.measure(Constraints.fixed(source.width, source.height))
        val visible = viewportZoomFrame(from, to, fraction())
        val scale = viewportZoomContentScale(source.size, visible.size)
        layout(visible.width, visible.height) {
            // 转场时只裁掉边缘，不拉伸内容，也不露出临时底色。顶部文本始终贴着窗口上沿。
            content.placeWithLayer(viewportZoomHorizontalOffset(source.size, visible.size, anchor), 0) {
                // 放大快照以右上角为裁切基准，使内容右边缘与逐帧插值的外框右边缘重合。
                transformOrigin = TransformOrigin(anchor.horizontal, 0f)
                scaleX = scale
                scaleY = scale
            }
        }
    }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
