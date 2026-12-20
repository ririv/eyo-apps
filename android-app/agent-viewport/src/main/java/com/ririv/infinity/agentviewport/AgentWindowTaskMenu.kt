package com.ririv.infinity.agentviewport

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

internal sealed interface AgentWindowActionAnchor {
    data object Fullscreen : AgentWindowActionAnchor
    data class Windowed(val frame: IntRect) : AgentWindowActionAnchor
}

internal val GripControlGap = 4.dp
private val DockBelowGripLift = 12.dp

internal fun agentWindowChromeFrame(safe: IntRect, anchor: AgentWindowActionAnchor): IntRect =
    if (anchor is AgentWindowActionAnchor.Windowed) anchor.frame else safe

internal fun agentCompactGripWidth(
    frame: IntRect, grip: IntRect, actionLeft: Int, gap: Int, maxWidth: Int,
): Int = (2 * minOf(grip.center.x - frame.left - gap, actionLeft - gap - grip.center.x))
    .coerceIn(0, maxWidth)

internal fun agentExpandedGripTop(grip: IntRect, dock: IntRect, safe: IntRect, titleHeight: Int, anchorHeight: Int): Int {
    val preferred = grip.center.y - minOf(titleHeight, anchorHeight) / 2
    val above = minOf(dock.top, safe.bottom)
    val below = maxOf(dock.bottom, safe.top)
    return when {
        grip.center.y >= below && safe.bottom - below >= titleHeight ->
            preferred.coerceIn(below, safe.bottom - titleHeight)
        grip.center.y < above && above - safe.top >= titleHeight ->
            preferred.coerceIn(safe.top, above - titleHeight)
        safe.bottom - below >= titleHeight -> below
        else -> (above - titleHeight).coerceAtLeast(safe.top)
    }
}

internal enum class AgentDockPlacement { ABOVE_WINDOW, NEAR_GRIP }

internal data class AgentWindowMenuPositions(
    val dock: IntOffset,
    val placement: AgentDockPlacement = AgentDockPlacement.NEAR_GRIP,
)

internal fun agentWindowTipCenter(
    positions: AgentWindowMenuPositions,
    focusedIndex: Int?,
    buttonSize: Int,
    buttonGap: Int,
    sideInset: Int,
): Int? = if (positions.placement == AgentDockPlacement.ABOVE_WINDOW && focusedIndex != null) {
    dockIconCenterX(positions.dock.x, sideInset, buttonSize, buttonGap, focusedIndex)
} else null

internal fun agentWindowMenuPositions(
    safe: IntRect,
    grip: IntRect,
    anchor: AgentWindowActionAnchor,
    dock: IntSize,
    outsideGap: Int,
    belowGripLift: Int,
): AgentWindowMenuPositions {
    fun clampX(x: Int, width: Int) = x.coerceIn(safe.left, maxOf(safe.left, safe.right - width))
    fun clampY(y: Int, height: Int) = y.coerceIn(safe.top, maxOf(safe.top, safe.bottom - height))
    val dockX = clampX(grip.center.x - dock.width / 2, dock.width)
    val below = grip.bottom - belowGripLift
    return when (anchor) {
        AgentWindowActionAnchor.Fullscreen -> AgentWindowMenuPositions(IntOffset(dockX, clampY(below, dock.height)))
        is AgentWindowActionAnchor.Windowed -> {
            val above = anchor.frame.top - outsideGap - dock.height
            if (above >= safe.top) AgentWindowMenuPositions(IntOffset(dockX, above), AgentDockPlacement.ABOVE_WINDOW)
            else AgentWindowMenuPositions(IntOffset(dockX, clampY(below, dock.height)))
        }
    }
}

/** 任务栏独立定位，选中的气泡决定小窗尖角的位置。 */
@Composable
internal fun AgentWindowTaskMenu(
    safeFrame: IntRect,
    gripFrame: IntRect,
    actionAnchor: AgentWindowActionAnchor,
    actionPlacement: AgentWindowActionPlacement?,
    expandedTitle: String?,
    onDismissRequest: () -> Unit,
    openWindowActions: () -> Unit,
    focusedIndex: Int?,
    onWindowTip: (Int?) -> Unit,
    originInWindow: IntOffset,
    taskDock: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val reportWindowTip by rememberUpdatedState(onWindowTip)
    val popupOrigin = safeFrame.topLeft + originInWindow
    val popupPosition = remember(popupOrigin) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
            ) = popupOrigin
        }
    }
    Popup(popupPosition, onDismissRequest, PopupProperties(focusable = true)) {
        DisposableEffect(Unit) { onDispose { reportWindowTip(null) } }
        SubcomposeLayout(
            modifier = with(density) { Modifier.size(safeFrame.width.toDp(), safeFrame.height.toDp()) },
        ) { constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val dismiss = subcompose(MenuSlot.Backdrop) {
                Box(Modifier.clickable(indication = null, interactionSource = null, onClick = onDismissRequest)
                    .clearAndSetSemantics { })
            }.single().measure(Constraints.fixed(width, height))
            val buttons = subcompose(MenuSlot.Dock, taskDock).single()
                .measure(Constraints(maxWidth = width, maxHeight = height))
            val usable = IntRect(safeFrame.topLeft, IntSize(width, height))
            val trigger = if (expandedTitle == null && actionPlacement != null) {
                subcompose(MenuSlot.WindowActions) {
                    AgentWindowActionTrigger(onClick = openWindowActions)
                }.single()
                    .measure(Constraints(maxWidth = width, maxHeight = height))
            } else null
            val positions = agentWindowMenuPositions(
                usable, gripFrame, actionAnchor, IntSize(buttons.width, buttons.height),
                outsideGap = 10.dp.roundToPx(), belowGripLift = DockBelowGripLift.roundToPx(),
            )
            val dockPosition = positions.dock - safeFrame.topLeft
            val dockFrame = IntRect(positions.dock, IntSize(buttons.width, buttons.height))
            val chromeFrame = agentWindowChromeFrame(usable, actionAnchor)
            val titleInset = 10.dp.roundToPx().coerceAtMost(chromeFrame.width / 2)
            val title = expandedTitle?.let {
                subcompose(MenuSlot.ExpandedTitle) { AgentExpandedGripTitle(it, onDismissRequest) }.single()
                    .measure(Constraints(
                        maxWidth = chromeFrame.width - 2 * titleInset,
                        maxHeight = maxOf(dockFrame.top - usable.top, usable.bottom - dockFrame.bottom).coerceAtLeast(0),
                    ))
            }
            val tipCenter = agentWindowTipCenter(
                positions, focusedIndex, DockButtonSize.roundToPx(), DockItemGap.roundToPx(), DockSideInset.roundToPx(),
            )
            val tipReporter = subcompose(MenuSlot.TipReporter) {
                Box(Modifier.onPlaced { reportWindowTip(tipCenter) })
            }.single().measure(Constraints.fixed(0, 0))
            layout(width, height) {
                dismiss.place(0, 0)
                if (trigger != null && actionPlacement != null) trigger.place(actionPlacement.origin - safeFrame.topLeft)
                // 窄屏的命中区可能相邻或略重叠，不能让控制入口挡住底下一颗可见气泡。
                buttons.place(dockPosition)
                if (title != null) {
                    val x = gripFaceLeft(gripFrame.center.x, title.width,
                        chromeFrame.left + titleInset, chromeFrame.right - titleInset)
                    val baseline = gripFrame.translate(IntOffset(0, -GripFaceRise.roundToPx()))
                    val y = agentExpandedGripTop(baseline, dockFrame, usable, title.height, 28.dp.roundToPx())
                    title.place(IntOffset(x, y) - safeFrame.topLeft)
                }
                tipReporter.place(0, 0)
            }
        }
    }
}

private enum class MenuSlot { Backdrop, Dock, WindowActions, ExpandedTitle, TipReporter }
