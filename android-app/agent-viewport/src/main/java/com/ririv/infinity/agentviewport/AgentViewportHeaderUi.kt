package com.ririv.infinity.agentviewport

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect

/** Web 标题栏槽位的窗内物理像素几何，圆底直径等于槽位高度。 */
data class AgentViewportHeaderPlacement(val frame: IntRect, val glyphSizePx: Int) {
    init {
        require(frame.width > 0 && glyphSizePx in 1..frame.height) { "标题栏图标尺寸无效" }
    }
}

/** 只保存当前 Web 标题栏的位置与任务菜单状态，不持有会话或窗口。 */
class AgentViewportHeaderUi {
    private sealed interface Slot {
        val threadId: AgentViewportThreadId
        val placement: AgentViewportHeaderPlacement

        data class Closed(override val threadId: AgentViewportThreadId, override val placement: AgentViewportHeaderPlacement) : Slot
        data class Open(override val threadId: AgentViewportThreadId, override val placement: AgentViewportHeaderPlacement) : Slot
    }

    private var slot by mutableStateOf<Slot?>(null)

    internal fun placementFor(threadId: AgentViewportThreadId): AgentViewportHeaderPlacement? =
        slot?.takeIf { it.threadId == threadId }?.placement

    internal fun isOpen(threadId: AgentViewportThreadId): Boolean =
        (slot as? Slot.Open)?.threadId == threadId

    fun place(threadId: AgentViewportThreadId, placement: AgentViewportHeaderPlacement) {
        slot = if (isOpen(threadId)) Slot.Open(threadId, placement) else Slot.Closed(threadId, placement)
    }

    internal fun open(threadId: AgentViewportThreadId) {
        val closed = slot as? Slot.Closed ?: return
        if (closed.threadId == threadId) slot = Slot.Open(threadId, closed.placement)
    }

    internal fun dismiss(threadId: AgentViewportThreadId) {
        val open = slot as? Slot.Open ?: return
        if (open.threadId == threadId) slot = Slot.Closed(threadId, open.placement)
    }

    fun clear(threadId: AgentViewportThreadId? = null) {
        if (threadId == null || slot?.threadId == threadId) slot = null
    }
}
