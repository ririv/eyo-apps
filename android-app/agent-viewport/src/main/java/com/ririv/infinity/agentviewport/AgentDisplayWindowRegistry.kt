package com.ririv.infinity.agentviewport

data class AgentDisplayWindowSnapshot(
    val id: AgentDisplayWindowId,
    val owner: AgentDisplayWindowOwner,
    val processId: AgentDisplayProcessId,
    val platformPid: Int,
    val title: String,
) {
    init {
        require(platformPid > 0) { "平台进程 PID 必须大于 0" }
    }
}

/** Receives complete event-driven window snapshots for one logical display. */
interface AgentDisplayWindowRegistry {
    fun replaceDisplayWindows(
        displayId: AgentDisplayId,
        windows: List<AgentDisplayWindowSnapshot>,
    ): Boolean
}
