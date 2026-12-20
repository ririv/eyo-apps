package com.ririv.infinity.agentviewport

import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskLocation
import com.ririv.infinity.virtualdisplay.AndroidDisplayTasks

internal sealed interface AndroidViewportNotice {
    val id: AndroidDisplayTaskId
    data class OnPrimary(override val id: AndroidDisplayTaskId) : AndroidViewportNotice
    data class OnOtherDisplay(override val id: AndroidDisplayTaskId) : AndroidViewportNotice
    data class Unconfirmed(override val id: AndroidDisplayTaskId) : AndroidViewportNotice
    data class Closed(override val id: AndroidDisplayTaskId) : AndroidViewportNotice
}

internal fun AgentViewportPane.Android.noticeFor(id: AndroidDisplayTaskId?): AndroidViewportNotice? {
    if (id == null) return null
    if (id in closedTasks) return AndroidViewportNotice.Closed(id)
    return when (tasks?.windows?.find { it.id == id }?.location) {
        AndroidDisplayTaskLocation.PRIMARY -> AndroidViewportNotice.OnPrimary(id)
        AndroidDisplayTaskLocation.OTHER_DISPLAY -> AndroidViewportNotice.OnOtherDisplay(id)
        AndroidDisplayTaskLocation.UNKNOWN -> AndroidViewportNotice.Unconfirmed(id)
        AndroidDisplayTaskLocation.ORIGIN, null -> null
    }
}

internal fun AgentViewportPane.Android.primaryHandoffTask(): AndroidDisplayTaskId? {
    if (noticeFor(selectedOffscreenTask) != null) return null
    val current = tasks ?: return null
    return current.focused?.takeIf { id -> current.windows.any { it.id == id && it.location == AndroidDisplayTaskLocation.ORIGIN } }
}

internal fun AgentViewportPane.Android.observeTasks(next: AndroidDisplayTasks): AgentViewportPane.Android {
    val live = next.windows.associateBy { it.id }
    val selected = selectedOffscreenTask ?: tasks?.focused
    // 选中窗口可能在下次采样前就移屏并退出；后台从未离屏的普通窗口关闭则不留气泡。
    val justClosed = tasks?.windows.orEmpty()
        .filter { it.id !in live && (it.id == selected || it.location != AndroidDisplayTaskLocation.ORIGIN) }
        .associateBy { it.id }
    val closed = (closedTasks - live.keys) + justClosed
    val preserveSelection = selected in closed || live[selected]?.let { it.location != AndroidDisplayTaskLocation.ORIGIN } == true
    return copy(
        tasks = next,
        selectedOffscreenTask = selected.takeIf { preserveSelection },
        closedTasks = closed,
        taskIcons = taskIcons.filterKeys { it in live || it in closed },
    )
}
