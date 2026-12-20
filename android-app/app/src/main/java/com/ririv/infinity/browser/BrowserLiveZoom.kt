package com.ririv.infinity.browser

import androidx.compose.ui.unit.IntRect
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.BrowserViewportZoomDirection
import com.ririv.infinity.agentviewport.viewportZoomFrame

internal data class BrowserLiveZoom(val from: IntRect, val to: IntRect, val direction: BrowserViewportZoomDirection) {
    val minimizes get() = direction.target == AgentViewportLayout.MINIMIZED
    // 系统窗只负责容纳整段动画；真正的可见外框由同一个 WebView 的裁切层决定。
    val envelope = IntRect(minOf(from.left, to.left), minOf(from.top, to.top),
        maxOf(from.right, to.right), maxOf(from.bottom, to.bottom))
    fun visualFrame(progress: Float) = viewportZoomFrame(from, to, progress)
    fun windowedFraction(progress: Float) = when (direction) {
        BrowserViewportZoomDirection.EXPAND -> 1f - progress
        BrowserViewportZoomDirection.RESTORE, BrowserViewportZoomDirection.MINIMIZE_FULLSCREEN -> progress
        BrowserViewportZoomDirection.MINIMIZE_WINDOW, BrowserViewportZoomDirection.EXPAND_PREVIEW -> 1f
    }
    fun visualAlpha(progress: Float) = if (minimizes) 1f - progress * progress else 1f
}
