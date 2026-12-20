package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntRect

enum class BrowserViewportZoomDirection(val source: AgentViewportLayout, val target: AgentViewportLayout) {
    EXPAND_PREVIEW(AgentViewportLayout.WINDOWED, AgentViewportLayout.WINDOWED),
    EXPAND(AgentViewportLayout.WINDOWED, AgentViewportLayout.FULLSCREEN),
    RESTORE(AgentViewportLayout.FULLSCREEN, AgentViewportLayout.WINDOWED),
    MINIMIZE_WINDOW(AgentViewportLayout.WINDOWED, AgentViewportLayout.MINIMIZED),
    MINIMIZE_FULLSCREEN(AgentViewportLayout.FULLSCREEN, AgentViewportLayout.MINIMIZED),
}

internal data class BrowserViewportZoomRequest(val direction: BrowserViewportZoomDirection, val from: IntRect, val to: IntRect) {
    val source get() = direction.source
    val target get() = direction.target
}
