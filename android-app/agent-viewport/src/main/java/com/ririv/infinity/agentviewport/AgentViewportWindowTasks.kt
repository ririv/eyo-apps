package com.ririv.infinity.agentviewport

import android.graphics.Bitmap
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId

internal sealed interface AgentViewportTaskId {
    data class Pane(val kind: AgentViewportPaneKind) : AgentViewportTaskId
    data class LinuxWindow(val windowId: AgentDisplayWindowId) : AgentViewportTaskId
    data class AndroidTask(val taskId: AndroidDisplayTaskId) : AgentViewportTaskId
}

internal data class AgentViewportTask(
    val id: AgentViewportTaskId,
    val kind: AgentViewportPaneKind,
    val title: String,
    val icon: Bitmap? = null,
    val noticeRes: Int? = null,
)

internal data class AgentViewportWindowTasks(
    val threadId: AgentViewportThreadId,
    val windows: List<AgentViewportTask>,
    val focused: AgentViewportTaskId?,
)

internal fun AgentWaylandDisplay.windowsOwnedBy(threadId: AgentViewportThreadId): List<AgentDisplayWindow> {
    val owner = AgentDisplayWindowOwner.Thread(threadId)
    return windows.values.filter { it.owner == owner }
}

/** 气泡栏仅投影本会话的副屏、Android 任务和 Linux 窗口。 */
internal fun AgentViewportState.visibleWindowTasks(): AgentViewportWindowTasks? {
    val viewport = visibleViewport ?: return null
    val workspace = workspaces.getValue(viewport.threadId)
    val tasks = workspace.panes.all.sortedBy { it.kind }.flatMap { pane ->
        val windows = when (pane) {
            is AgentViewportPane.Android -> (pane.tasks?.windows.orEmpty() + pane.closedTasks.values).sortedBy { it.id.rootTaskId }.map {
                AgentViewportTask(
                    AgentViewportTaskId.AndroidTask(it.id), pane.kind, it.label,
                    pane.taskIcons[it.id] ?: it.icon, pane.noticeFor(it.id)?.titleRes,
                )
            }
            is AgentViewportPane.Wayland -> waylandDisplays[pane.displayId]?.windowsOwnedBy(viewport.threadId).orEmpty().map {
                AgentViewportTask(AgentViewportTaskId.LinuxWindow(it.id), pane.kind, it.title)
            }
            is AgentViewportPane.Browser, is AgentViewportPane.DebugBrowser, is AgentViewportPane.Vnc -> emptyList()
        }
        windows.ifEmpty {
            val icon = when (pane) {
                is AgentViewportPane.Browser -> pane.browserState.siteIcon
                is AgentViewportPane.DebugBrowser -> pane.browserState.siteIcon
                else -> null
            }
            listOf(AgentViewportTask(AgentViewportTaskId.Pane(pane.kind), pane.kind, pane.title, icon))
        }
    }
    val foregroundId = AgentViewportTaskId.Pane(viewport.pane.kind)
    val focusId = when (val pane = viewport.pane) {
        is AgentViewportPane.Android -> (pane.selectedOffscreenTask ?: pane.tasks?.focused)?.let(AgentViewportTaskId::AndroidTask)
            ?: foregroundId.takeIf { id -> tasks.any { it.id == id } }
        is AgentViewportPane.Wayland -> {
            val focus = waylandDisplays[pane.displayId]?.focus as? AgentDisplayWindowFocus.Focused
            focus?.windowId?.let(AgentViewportTaskId::LinuxWindow)
                ?.takeIf { id -> tasks.any { it.id == id } }
                ?: foregroundId.takeIf { id -> tasks.any { it.id == id } }
        }
        else -> foregroundId
    }
    return AgentViewportWindowTasks(viewport.threadId, tasks, focusId)
}

internal fun AgentViewportWindowTasks.quickWindows(
    recent: List<AgentViewportTaskId>,
    limit: Int = 3,
): List<AgentViewportTask> {
    val visible = windowsByRecency(recent).take(limit).map(AgentViewportTask::id)
    // 最近操作只决定入选名单，选中后同一组气泡不互换位置。
    return windows.filter { it.id in visible }
}

internal fun List<AgentViewportTaskId>.withRecentWindow(windowId: AgentViewportTaskId) =
    listOf(windowId) + filterNot { it == windowId }

internal fun AgentViewportWindowTasks.windowsByRecency(recent: List<AgentViewportTaskId>): List<AgentViewportTask> {
    val available = windows.associateBy(AgentViewportTask::id)
    return (listOfNotNull(focused) + recent + available.keys).distinct().mapNotNull(available::get)
}
