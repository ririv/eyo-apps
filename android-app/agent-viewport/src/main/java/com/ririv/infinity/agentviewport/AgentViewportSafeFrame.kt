package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize

/** Host-local frame shared by fullscreen content and the window transition. */
internal fun viewportSafeFrame(window: IntSize, left: Int, top: Int, right: Int, bottom: Int): IntRect {
    val minX = left.coerceIn(0, window.width)
    val minY = top.coerceIn(0, window.height)
    return IntRect(minX, minY, (window.width - right).coerceIn(minX, window.width),
        (window.height - bottom).coerceIn(minY, window.height))
}

/** Preserve each pane's existing top and side layout while reserving the host's bottom inset. */
internal fun viewportFullscreenFrame(
    window: IntSize, safe: IntRect, pane: AgentViewportPaneKind?, navigationLeft: Int, navigationRight: Int,
): IntRect {
    val browser = pane == AgentViewportPaneKind.BROWSER || pane == AgentViewportPaneKind.DEBUG_BROWSER
    return viewportSafeFrame(
        window,
        if (browser) navigationLeft else 0,
        if (pane == AgentViewportPaneKind.ANDROID) 0 else safe.top,
        if (browser) navigationRight else 0,
        window.height - safe.bottom,
    )
}
