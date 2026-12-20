package com.ririv.infinity.agentviewport

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Size
import androidx.compose.ui.geometry.Offset
import com.ririv.infinity.displaypane.RetainedDisplayPane
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.displaypane.WebViewPaneState
import kotlinx.coroutines.flow.StateFlow

/** Connects the workspace to a browser whose native window is owned by another process. */
interface AgentBrowserWorkspacePort {
    fun open(thread: AgentViewportThreadId, browser: AgentViewportPane.Browser, size: Size): AgentBrowserWorkspacePage
}

interface AgentBrowserWorkspacePage : RetainedDisplayPane {
    val windowReference: StateFlow<Size>
    fun observeBrowserState(observer: (WebViewPaneState) -> Unit): AutoCloseable
    fun executeBrowserCommand(command: WebViewPaneCommand): Boolean
    fun setRequestedUrl(url: String)
    fun present(window: AgentBrowserWindowProjection, onAction: (AgentBrowserWindowAction) -> Unit)
    fun hideWindow()
}


data class AgentBrowserWindowProjection(
    val frame: Rect,
    val surfaceColor: Int,
    val safeFrame: Rect,
    val grip: Rect,
    val layout: AgentViewportLayout,
    val toolbar: AgentBrowserToolbarAppearance?,
    val interactive: Boolean,
    val threadId: AgentViewportThreadId,
    val tasks: List<AgentBrowserWindowTask>,
    val focused: String?,
    val gesture: AgentBrowserWindowGesture?,
    val previewOnly: Boolean,
    val transition: AgentBrowserWindowTransition? = null,
)

sealed interface AgentBrowserWindowGesture {
    data object MovingPreview : AgentBrowserWindowGesture
    data class Resizing(val corner: AgentWindowCorner) : AgentBrowserWindowGesture
}

data class AgentBrowserWindowTransition(val direction: BrowserViewportZoomDirection, val from: Rect)

data class AgentBrowserWindowTask(val key: String, val kind: String, val title: String, val icon: Bitmap?)

sealed interface AgentBrowserWindowAction {
    data class SelectTask(val key: String) : AgentBrowserWindowAction
    data class Layout(val value: AgentViewportLayout) : AgentBrowserWindowAction
    data object Close : AgentBrowserWindowAction
    data class DragStart(val position: Offset) : AgentBrowserWindowAction
    data class DragMove(val position: Offset) : AgentBrowserWindowAction
    data object DragEnd : AgentBrowserWindowAction
    data object CancelDrag : AgentBrowserWindowAction
    data class ResizeStart(val corner: AgentWindowCorner, val position: Offset) : AgentBrowserWindowAction
    data class ResizeMove(val position: Offset) : AgentBrowserWindowAction
    data class ResizeEnd(val confirmed: Boolean) : AgentBrowserWindowAction
    data class ResizeStep(val direction: Int) : AgentBrowserWindowAction
    data object ExpandPreview : AgentBrowserWindowAction
    data class Tip(val x: Int?) : AgentBrowserWindowAction
}

internal fun AgentViewportTaskId.browserWireKey(): String = when (this) {
    is AgentViewportTaskId.Pane -> "pane:${kind.name}"
    is AgentViewportTaskId.AndroidTask -> "android:${taskId.displayId}:${taskId.rootTaskId}"
    is AgentViewportTaskId.LinuxWindow -> when (val id = windowId) {
        is AgentDisplayWindowId.Wayland -> "wayland:${id.value}"
        is AgentDisplayWindowId.X11 -> "x11:${id.value}"
    }
}
