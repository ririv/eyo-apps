package com.ririv.infinity.graphicslaunchconfig

/**
 * 远端 Wayland 转发的显式参数。
 *
 * 这里只描述跨端协议，不持有 SSH 凭据，也不启动外部进程。真正的传输实现
 * 由执行 Provider 注入，避免把 Termux、内置执行器和桌面 SSH 混成一条链路。
 */
data class RemoteWaylandForwardingRequest(
    val host: String,
    val user: String,
    val port: Int = 22,
    val remoteCommand: List<String>,
    val remoteWaypipe: String = "waypipe",
)

data class RemoteWaylandForwardingPlan(
    val localWaypipe: String,
    val remoteCommand: List<String>,
    val probeCommand: List<String>,
    val requiredRemotePrograms: List<String>,
)

/** 构造 Linux Wayland 的 waypipe 端到端命令；不替用户安装依赖或选择 SSH 认证。 */
object RemoteWaylandForwardingPlanner {
    fun plan(
        request: RemoteWaylandForwardingRequest,
        localWaypipe: String = "waypipe",
    ): RemoteWaylandForwardingPlan {
        require(request.host.isNotBlank()) { "远端主机不能为空" }
        require(request.user.isNotBlank()) { "远端用户名不能为空" }
        require(request.port in 1..65535) { "远端 SSH 端口无效" }
        require(request.remoteCommand.isNotEmpty()) { "远端图形命令不能为空" }
        require(request.remoteWaypipe.isNotBlank()) { "远端 waypipe 路径不能为空" }

        val sshTarget = "${request.user}@${request.host}"
        val remoteServer = buildList {
            add(request.remoteWaypipe)
            add("server")
            add("--")
            addAll(request.remoteCommand)
        }
        return RemoteWaylandForwardingPlan(
            localWaypipe = localWaypipe,
            remoteCommand = listOf(
                "ssh",
                "-p",
                request.port.toString(),
                sshTarget,
                *remoteServer.toTypedArray(),
            ),
            probeCommand = listOf(
                "command",
                "-v",
                request.remoteWaypipe,
            ),
            requiredRemotePrograms = listOf(request.remoteWaypipe) + request.remoteCommand.first(),
        )
    }
}
