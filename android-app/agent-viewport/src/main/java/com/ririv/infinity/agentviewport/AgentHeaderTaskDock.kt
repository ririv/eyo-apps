package com.ririv.infinity.agentviewport

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

internal data class AgentHeaderDock(
    val safeFrame: IntRect,
    val placement: AgentViewportHeaderPlacement,
    val expanded: Boolean,
    val dismiss: () -> Unit,
    val colors: AgentViewportHeaderBubbleColors,
    val selectedPreview: AgentViewportTaskId?,
    val choosePreview: (AgentViewportTaskId) -> Unit,
    val preview: @Composable (IntSize) -> Unit,
)

internal fun headerTaskRowOrigin(safe: IntRect, anchor: IntRect, rowWidth: Int, button: Int): IntOffset =
    IntOffset(
        (anchor.center.x + button / 2 - rowWidth).coerceIn(safe.left, maxOf(safe.left, safe.right - rowWidth)),
        anchor.center.y - button / 2,
    )

/** 气泡从标题栏按钮的位置展开，菜单位置不参与 Web 页面布局。 */
@Composable
internal fun AgentHeaderTaskDock(
    dock: AgentHeaderDock,
    windows: List<AgentViewportTask>,
    hidden: Boolean,
    bubble: @Composable (AgentViewportTask, Boolean, Float) -> Unit,
    more: @Composable (Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val safe = dock.safeFrame
    val anchor = dock.placement.frame
    val slots = windows.size + if (hidden) 1 else 0
    val button = with(density) { DockButtonSize.roundToPx() }
    val gap = with(density) { DockItemGap.roundToPx() }
    val stack = with(density) { 5.dp.roundToPx() }
    val rowWidth = slots * button + (slots - 1).coerceAtLeast(0) * gap
    val origin = headerTaskRowOrigin(safe, anchor, rowWidth, button)
    val center = anchor.center.x - button / 2
    val progress by animateFloatAsState(if (dock.expanded) 1f else 0f, tween(240, easing = FastOutSlowInEasing))
    val interactive = dock.expanded && progress >= .85f

    BackHandler(enabled = dock.expanded, onBack = dock.dismiss)
    if (dock.expanded) {
        Box(with(density) {
            Modifier.absoluteOffset { safe.topLeft }.size(safe.width.toDp(), safe.height.toDp())
                .clickable(interactionSource = null, indication = null, onClick = dock.dismiss)
                .clearAndSetSemantics {}
        })
        val margin = with(density) { 12.dp.roundToPx() }.coerceAtMost(safe.width / 2)
        val top = origin.y + button + with(density) { 8.dp.roundToPx() }
        val width = minOf(safe.width - 2 * margin, with(density) { MinimizedPreviewWidthLimit.roundToPx() })
        val height = minOf(safe.bottom - top - margin, with(density) { MinimizedPreviewHeightLimit.roundToPx() })
        if (width > 0 && height > 0) {
            val x = (anchor.right - width).coerceIn(safe.left + margin, safe.right - margin - width)
            Box(with(density) {
                Modifier.absoluteOffset { IntOffset(x, top) }
                    .size(width.toDp(), height.toDp())
                    .graphicsLayer {
                        alpha = progress
                        translationY = -8.dp.toPx() * (1f - progress)
                    }
            }, contentAlignment = AbsoluteAlignment.TopRight) { dock.preview(IntSize(width, height)) }
        }
    }

    for ((index, window) in windows.withIndex()) key(window.id) {
        val targetX by animateIntAsState(
            origin.x + index * (button + gap),
            tween(240, easing = FastOutSlowInEasing),
        )
        val startX = when {
            windows.size == 1 -> center
            index == 0 -> center - stack
            else -> center + stack
        }
        Box(
            Modifier.absoluteOffset {
                IntOffset((startX + (targetX - startX) * progress).roundToInt(), origin.y)
            }.zIndex(if (index == 0) 1f else 0f).graphicsLayer {
                if (index >= 2) alpha = progress
            },
        ) {
            bubble(window, interactive, if (index == 1) 1f - progress else 0f)
        }
    }
    if (hidden) {
        val end = origin.x + windows.size * (button + gap)
        Box(Modifier.absoluteOffset {
            IntOffset((center + (end - center) * progress).roundToInt(), origin.y)
        }.graphicsLayer { alpha = progress }) {
            more(interactive)
        }
    }
}
