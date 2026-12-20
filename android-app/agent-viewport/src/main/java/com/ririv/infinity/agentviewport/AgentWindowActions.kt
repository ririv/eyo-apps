package com.ririv.infinity.agentviewport

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.ririv.infinity.nativecomposer.NativeControlButton

internal val WindowActionSize = 44.dp
internal val WindowActionInset = 4.dp
internal val WindowActionFaceInset = 3.dp

internal data class AgentWindowActionPlacement(
    val origin: IntOffset,
    val faceShiftY: Int,
    val leftLimit: Int,
)

internal fun agentWindowActionPlacement(
    safe: IntRect, grip: IntRect, anchor: AgentWindowActionAnchor, size: Int, inset: Int, gripFaceRise: Int,
): AgentWindowActionPlacement? {
    val origin = agentWindowActionOrigin(safe, anchor, size, inset) ?: return null
    return AgentWindowActionPlacement(
        origin, grip.center.y - gripFaceRise - origin.y - size / 2,
        leftLimit = safe.left,
    )
}

internal fun agentWindowActionOrigin(
    safe: IntRect, anchor: AgentWindowActionAnchor, size: Int, inset: Int,
): IntOffset? {
    val frame = when (anchor) {
        AgentWindowActionAnchor.Fullscreen -> safe
        is AgentWindowActionAnchor.Windowed -> anchor.frame
    }
    val proposed = IntOffset(frame.right - inset - size, frame.top + inset)
    return IntOffset(
        proposed.x.coerceIn(safe.left, maxOf(safe.left, safe.right - size)),
        proposed.y.coerceIn(safe.top, maxOf(safe.top, safe.bottom - size)),
    )
}

@Composable
internal fun AgentWindowActionTrigger(enabled: Boolean = true, onClick: () -> Unit) {
    NativeControlButton(stringResource(R.string.agent_viewport_window_actions),
        enabled = enabled, modifier = Modifier.size(WindowActionSize).semantics { role = Role.Button }, onClick = onClick) {}
}

@Composable
internal fun rememberWindowActionProgress(layout: AgentViewportLayout, expanded: Boolean): Float {
    val transition = remember(layout) { Animatable(0f) }
    LaunchedEffect(expanded, transition) {
        transition.animateTo(
            if (expanded) 1f else 0f,
            tween(if (expanded) 240 else 180, easing = FastOutSlowInEasing),
        )
    }
    return transition.value
}

internal data class WindowActionGeometry(
    val row: WindowActionRow, val hitFrame: IntRect, val faceInset: Int, val collapsedFaceWidth: Int,
) {
    val expandedFaceWidth: Int get() = hitFrame.width - 2 * faceInset
}

internal fun Density.windowActionGlassFrame(geometry: WindowActionGeometry, progress: Float): IntRect {
    val width = androidx.compose.ui.util.lerp(geometry.collapsedFaceWidth, geometry.expandedFaceWidth, progress)
    val height = lerp(WindowActionCollapsedHeight, WindowActionExpandedHeight, progress).roundToPx()
    val right = geometry.hitFrame.right - geometry.faceInset
    val top = geometry.hitFrame.center.y - height / 2
    return IntRect(right - width, top, right, top + height)
}

internal fun Density.windowActionGeometry(
    placement: AgentWindowActionPlacement, row: WindowActionRow,
): WindowActionGeometry {
    val hit = WindowActionSize.roundToPx()
    val right = placement.origin.x + hit
    // 右边缘锚定在按钮上；左侧空间不足就均分可用空间，不把胶囊翻到右边或推出窗口。
    val left = maxOf(placement.leftLimit, right - hit * row.buttonCount)
    val top = placement.origin.y + placement.faceShiftY
    val faceInset = WindowActionFaceInset.roundToPx()
    val collapsed = minOf(WindowActionCollapsedWidth.roundToPx(), right - left - 2 * faceInset)
    return WindowActionGeometry(row, IntRect(left, top, right, top + hit), faceInset, collapsed)
}

internal data class AgentWindowCloseControl(val label: Int, val perform: () -> Unit)

@Composable
internal fun AgentWindowActionButtons(
    layout: AgentViewportLayout,
    enabled: Boolean,
    closeWindow: AgentWindowCloseControl?,
    runOnPrimary: (() -> Unit)?,
    changeLayout: (AgentViewportLayout) -> Unit,
    modifier: Modifier,
) {
    val full = layout == AgentViewportLayout.FULLSCREEN
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier) {
            val hit = Modifier.weight(1f).height(WindowActionSize)
            WindowAction(stringResource(closeWindow?.label ?: R.string.agent_viewport_close), enabled && closeWindow != null, hit) {
                closeWindow?.perform()
            }
            WindowAction(stringResource(R.string.agent_viewport_minimize), enabled, hit) {
                changeLayout(AgentViewportLayout.MINIMIZED)
            }
            WindowAction(
                stringResource(if (full) R.string.agent_viewport_enter_window else R.string.agent_viewport_maximize), enabled, hit,
            ) { changeLayout(if (full) AgentViewportLayout.WINDOWED else AgentViewportLayout.FULLSCREEN) }
            if (runOnPrimary != null) {
                WindowAction(stringResource(R.string.agent_viewport_run_on_primary), enabled, hit, runOnPrimary)
            }
        }
    }
}

@Composable
private fun WindowAction(title: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    NativeControlButton(title, enabled = enabled,
        modifier = modifier.semantics { role = Role.Button }, onClick = onClick) {}
}
