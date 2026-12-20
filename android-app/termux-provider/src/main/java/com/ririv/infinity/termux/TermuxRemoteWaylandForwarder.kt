package com.ririv.infinity.termux

import android.util.Base64
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.WaylandWireProxyResult
import com.ririv.infinity.guibridge.WaylandWireProxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 本地 Wayland 转发后端；远端目标可以是任意提供 waypipe server 的 Linux 主机。 */
internal interface RemoteWaylandForwarder : AutoCloseable {
    fun start(
        threadId: AgentViewportThreadId,
        host: String,
        user: String,
        port: Int,
        command: List<String>,
    ): RemoteWaylandSession
}

/**
 * 使用 Termux 作为 Android 本地 waypipe/ssh 执行后端。
 *
 * Termux 不是远端环境；它只负责手机侧的 waypipe client、socket relay 和 SSH。
 */
internal class TermuxRemoteWaylandForwarder(
    private val agentViewportViewModel: AgentViewportViewModel,
    private val commandClient: TermuxRunCommandClient,
) : RemoteWaylandForwarder {
    private val sessions = ConcurrentHashMap<String, RemoteWaylandSession>()

    override fun close() {
        sessions.values.forEach(RemoteWaylandSession::close)
        sessions.clear()
    }

    override fun start(
        threadId: AgentViewportThreadId,
        host: String,
        user: String,
        port: Int,
        command: List<String>,
    ): RemoteWaylandSession {
        require(host.isNotBlank()) { "远端主机不能为空" }
        require(user.isNotBlank()) { "远端用户名不能为空" }
        require(port in 1..65535) { "远端 SSH 端口无效" }
        require(command.isNotEmpty()) { "远端图形命令不能为空" }
        check(commandClient.isAvailable()) { "Termux 未安装或 RUN_COMMAND 服务不可用" }

        val proxy = when (
            val result = agentViewportViewModel.openWaylandWireProxy(threadId, 10_000)
        ) {
            WaylandWireProxyResult.NoSession -> error("当前会话没有打开 Wayland 副屏")
            is WaylandWireProxyResult.Connected -> result.proxy
        }
        val relay = try {
            TermuxWaylandRelay.start(proxy.socketPath)
        } catch (error: Exception) {
            proxy.close()
            throw error
        }
        val directory = "${TermuxEnvironmentPaths.HOME}/.infinity/remote-wayland/${UUID.randomUUID()}"
        return try {
            val script = buildScript(
                directory = directory,
                relay = relay,
                host = host,
                user = user,
                port = port,
                command = command,
            )
            val encoded = Base64.encodeToString(script.toByteArray(), Base64.NO_WRAP)
            val result = commandClient.execute(
                executable = TermuxEnvironmentPaths.SHELL,
                arguments = listOf(
                    "-c",
                    "mkdir -p \"\$1\"; echo \"\$2\" | base64 -d > \"\$1/start.sh\"; chmod 700 \"\$1/start.sh\"; nohup \"\$1/start.sh\" > \"\$1/session.log\" 2>&1 & echo \"\$!\"",
                    "infinity-remote-wayland-start",
                    directory,
                    encoded,
                ),
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = 10,
            )
            check(result.exitCode == 0) {
                result.stderr.trim().ifEmpty { "启动远端 Wayland 会话失败" }
            }
            RemoteWaylandSession(
                directory = directory,
                processId = result.stdout.trim().lineSequence().lastOrNull().orEmpty(),
                proxy = proxy,
                relay = relay,
                commandClient = commandClient,
            ).also { session ->
                sessions.put(threadId.value, session)?.close()
            }
        } catch (error: Exception) {
            relay.close()
            proxy.close()
            throw error
        }
    }

    private fun buildScript(
        directory: String,
        relay: TermuxWaylandRelay,
        host: String,
        user: String,
        port: Int,
        command: List<String>,
    ): String {
        val compositorSocket = "$directory/compositor.sock"
        val waypipeSocket = "$directory/waypipe.sock"
        // 远端目录不可假设存在；/tmp 是 OpenSSH Unix reverse-forward 可直接创建的路径。
        val remoteSocket = "/tmp/infinity-waypipe-${UUID.randomUUID()}.sock"
        val commandLine = command.joinToString(" ", transform = ::shellQuote)
        val remoteCommand = listOf(
            "runtime=\"${'$'}{XDG_RUNTIME_DIR:-/run/user/${'$'}(id -u)}\";",
            "for socket in \"${'$'}{runtime}\"/wayland-*; do",
            "if [ -S \"${'$'}{socket}\" ]; then",
            "export XDG_RUNTIME_DIR=\"${'$'}{runtime}\";",
            "export WAYLAND_DISPLAY=\"${'$'}{socket##*/}\";",
            "break; fi; done;",
            "test -n \"${'$'}{WAYLAND_DISPLAY:-}\";",
            "exec waypipe --socket ${shellQuote(remoteSocket)} server -- $commandLine",
        ).joinToString(" ")
        return """
            |#!/data/data/com.termux/files/usr/bin/bash
            |set -eu
            |directory=${shellQuote(directory)}
            |mkdir -p "${'$'}directory"
            |exec 3<>/dev/tcp/127.0.0.1/${relay.port}
            |printf '%s\n' ${shellQuote(relay.token)} >&3
            |${TermuxEnvironmentPaths.PREFIX}/bin/socat UNIX-LISTEN:${shellQuote(compositorSocket)},fork FD:3 &
            |socat_pid=${'$'}!
            |WAYLAND_DISPLAY=${shellQuote(compositorSocket)} ${TermuxEnvironmentPaths.PREFIX}/bin/waypipe --socket ${shellQuote(waypipeSocket)} client &
            |client_pid=${'$'}!
            |count=0
            |while [ ! -S ${shellQuote(waypipeSocket)} ] && [ "${'$'}count" -lt 100 ]; do
            |  sleep 0.05
            |  count=${'$'}((count + 1))
            |done
            |[ -S ${shellQuote(waypipeSocket)} ]
            # The SSH peer is an arbitrary Linux host, not the Android Termux
            # environment. Resolve its waypipe from the remote PATH instead of
            # leaking the local Termux prefix into the remote command.
            # Quote once for the local Termux shell and once more for the
            # remote login shell; otherwise SSH strips the script quotes before
            # `sh -lc` receives them and expands the Wayland variables locally.
            |ssh -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o StreamLocalBindUnlink=yes -o ExitOnForwardFailure=yes -p ${port} -R ${shellQuote("$remoteSocket:$waypipeSocket")} ${shellQuote("$user@$host")} sh -lc ${shellQuote(shellQuote(remoteCommand))}
            |status=${'$'}?
            |kill "${'$'}client_pid" "${'$'}socat_pid" 2>/dev/null || true
            |exit "${'$'}status"
        """.trimMargin()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}

internal class RemoteWaylandSession(
    private val directory: String,
    private val processId: String,
    private val proxy: WaylandWireProxy,
    private val relay: TermuxWaylandRelay,
    private val commandClient: TermuxRunCommandClient,
) : AutoCloseable {
    override fun close() {
        if (processId.isNotBlank()) {
            runCatching {
                commandClient.execute(
                    executable = TermuxEnvironmentPaths.SHELL,
                    arguments = listOf("-c", "kill \"\$1\" 2>/dev/null || true; rm -rf -- \"\$2\"", "infinity-remote-wayland-stop", processId, directory),
                    workingDirectory = TermuxEnvironmentPaths.HOME,
                    timeoutSeconds = 5,
                )
            }
        }
        relay.close()
        proxy.close()
    }
}
