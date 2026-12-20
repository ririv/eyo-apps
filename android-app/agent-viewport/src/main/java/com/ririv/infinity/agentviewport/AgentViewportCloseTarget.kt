package com.ririv.infinity.agentviewport

import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import java.util.UUID

/** The window controls close a selected window, not its conversation workspace. */
internal sealed interface AgentViewportCloseTarget {
    data class Pane(val pane: AgentViewportPane) : AgentViewportCloseTarget
    data class AndroidTask(val instanceId: UUID, val taskId: AndroidDisplayTaskId) : AgentViewportCloseTarget
    data class ClosedAndroidTask(val instanceId: UUID, val taskId: AndroidDisplayTaskId) : AgentViewportCloseTarget
}

internal fun VisibleAgentViewport.closeTarget(): AgentViewportCloseTarget? = when (val selected = pane) {
    is AgentViewportPane.Android -> {
        val taskId = selected.selectedOffscreenTask ?: selected.tasks?.focused
        if (taskId == null) {
            // 还没收到任务列表时，不能把「未知」当成空副屏释放。
            AgentViewportCloseTarget.Pane(selected).takeIf {
                selected.tasks?.windows?.isEmpty() == true && selected.closedTasks.isEmpty()
            }
        } else when (selected.noticeFor(taskId)) {
            is AndroidViewportNotice.Closed -> AgentViewportCloseTarget.ClosedAndroidTask(selected.instanceId, taskId)
            is AndroidViewportNotice.OnOtherDisplay, is AndroidViewportNotice.Unconfirmed -> null
            is AndroidViewportNotice.OnPrimary, null -> AgentViewportCloseTarget.AndroidTask(selected.instanceId, taskId)
        }
    }
    is AgentViewportPane.Browser, is AgentViewportPane.DebugBrowser, is AgentViewportPane.Wayland, is AgentViewportPane.Vnc ->
        AgentViewportCloseTarget.Pane(selected)
}
