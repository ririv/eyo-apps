package com.ririv.infinity.displaytools

import android.content.Context
import android.util.Log
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.WaylandWireProxyResult
import com.ririv.infinity.guibridge.WaylandWireProxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.SshAuthentication
import uniffi.infinity_app_host.SshExecutionMode
import uniffi.infinity_app_host.SshExecutionProviderConfiguration
import uniffi.infinity_app_host.SshHostKeyVerification
import uniffi.infinity_app_host.SshWaylandForwardStatus

/** Uses Eyo's russh provider directly; Termux is deliberately not involved. */
class SshRemoteWaylandForwarder(
    private val agentViewportViewModel: AgentViewportViewModel,
    private val engine: () -> CodexEngine?,
    private val appContext: Context,
) : AutoCloseable {
    private val sessions = ConcurrentHashMap<String, Session>()

    fun start(threadId: AgentViewportThreadId, arguments: JSONObject) {
        Log.i(TAG, "starting remote Wayland forward thread=${threadId.value}")
        val currentEngine = requireNotNull(engine()) { "Eyo 执行引擎尚未初始化" }
        val host = arguments.getString("host")
        val username = arguments.getString("user")
        val port = arguments.optInt("port", 22)
        val command = arguments.getJSONArray("command").toCommand()
        val authentication = parseAuthentication(arguments.getJSONObject("authentication"))
        val verification = parseVerification(arguments.getJSONObject("hostKeyVerification"))
        val remoteSocket = "/tmp/infinity-wayland-${UUID.randomUUID()}.sock"
        val proxy = when (val result = agentViewportViewModel.openWaylandWireProxy(threadId, 10_000)) {
            WaylandWireProxyResult.NoSession -> {
                // 远端图形转发本身已经明确表达了“需要副屏”；不要要求模型额外记住
                // 一个无业务意义的 wayland_display.open 顺序，否则合法的单次 remote_open 会失败。
                agentViewportViewModel.openWayland(threadId, "远端 Linux")
                when (val retry = agentViewportViewModel.openWaylandWireProxy(threadId, 10_000)) {
                    WaylandWireProxyResult.NoSession -> error("无法准备 Wayland 副屏")
                    is WaylandWireProxyResult.Connected -> retry.proxy
                }
            }
            is WaylandWireProxyResult.Connected -> result.proxy
        }
        Log.i(TAG, "Wayland wire proxy ready")
        val configuration = SshExecutionProviderConfiguration(
            host = host,
            port = port.toUShort(),
            username = username,
            authentication = authentication,
            hostKeyVerification = verification,
            mode = SshExecutionMode.WaylandForward(
                remoteCommand = remoteCommand(remoteSocket, command),
                remoteSocket = remoteSocket,
                localSocket = proxy.socketPath,
            ),
            connectTimeoutMs = 15_000u,
            keepaliveIntervalMs = 30_000u,
            keepaliveMax = 3u,
        )
        val sessionId = "remote-wayland-${threadId.value}"
        try {
            Log.i(TAG, "calling Rust SSH Wayland provider session=$sessionId")
            runBlocking { currentEngine.startSshWaylandForward(sessionId, configuration) }
            Log.i(TAG, "remote SSH Wayland forward connected session=$sessionId")
            sessions.put(threadId.value, Session(currentEngine, sessionId, proxy))?.close()
        } catch (error: Exception) {
            // 远端程序输出可能包含文件内容或凭据；错误通过工具结果返回，不写入系统日志。
            Log.e(TAG, "remote SSH Wayland forward failed type=${error.javaClass.simpleName}")
            proxy.close()
            throw error
        }
    }

    fun status(threadId: AgentViewportThreadId): JSONObject? {
        val session = sessions[threadId.value] ?: return null
        return when (val status = session.engine.sshWaylandForwardStatus(session.id)) {
            SshWaylandForwardStatus.Running -> JSONObject().put("type", "running")
            is SshWaylandForwardStatus.Completed -> JSONObject()
                .put("type", "completed")
                .put("observedBytes", status.observedBytes.toLong())
                .put("omittedBytes", status.omittedBytes.toLong())
            is SshWaylandForwardStatus.ExitedWithError -> JSONObject()
                .put("type", "exitedWithError")
                .put("exitStatus", status.exitStatus.toLong())
                .put("diagnostic", status.diagnostic)
            is SshWaylandForwardStatus.Signaled -> JSONObject()
                .put("type", "signaled")
                .put("signal", status.signal)
                .put("diagnostic", status.diagnostic)
            is SshWaylandForwardStatus.Disconnected -> JSONObject()
                .put("type", "disconnected")
                .put("diagnostic", status.diagnostic)
            is SshWaylandForwardStatus.MonitorFailed -> JSONObject()
                .put("type", "monitorFailed")
                .put("diagnostic", status.diagnostic)
        }
    }

    override fun close() {
        sessions.values.forEach(Session::close)
        sessions.clear()
    }

    private data class Session(
        val engine: CodexEngine,
        val id: String,
        val proxy: WaylandWireProxy,
    ) : AutoCloseable {
        override fun close() {
            runCatching { engine.stopSshWaylandForward(id) }
            proxy.close()
        }
    }

    private fun parseAuthentication(value: JSONObject): SshAuthentication = when (value.getString("type")) {
        "password" -> SshAuthentication.Password(value.getString("password"))
        "privateKeyFile" -> SshAuthentication.PrivateKeyFile(
            path = value.getString("path"),
            passphrase = value.optString("passphrase").takeIf { it.isNotEmpty() },
        )
        else -> error("不支持的 SSH 认证方式")
    }

    private fun parseVerification(value: JSONObject): SshHostKeyVerification {
        // 模型有时会把和类型写成 fingerprint/sha256，而不是协议文档中的
        // sha256Fingerprint；这里按字段语义解析，不把等价的显式输入误判为不支持。
        val type = value.optString("type").ifBlank { value.optString("method") }
        return when (type) {
            "sha256Fingerprint", "sha256", "fingerprint", "sha256_fingerprint" ->
                SshHostKeyVerification.Sha256Fingerprint(
                    value.optString("fingerprint").ifBlank { value.getString("value") },
                )
            "knownHostsFile", "known_hosts_file", "knownHosts" ->
                SshHostKeyVerification.KnownHostsFile(
                    value.optString("path").ifBlank { value.getString("file") },
                )
            else -> error("不支持的 SSH 主机密钥验证方式: $type")
        }
    }

    private fun remoteCommand(socket: String, command: List<String>): String {
        val commandLine = command.joinToString(" ", transform = ::shellQuote)
        return "exec 2>&1; " +
            "runtime=\"\${XDG_RUNTIME_DIR:-/run/user/\$(id -u)}\"; " +
            "for candidate in \"\${runtime}\"/wayland-*; do " +
            "if [ -S \"\$candidate\" ]; then export XDG_RUNTIME_DIR=\"\$runtime\"; " +
            "export WAYLAND_DISPLAY=\"\${candidate##*/}\"; break; fi; done; " +
            "test -n \"\${WAYLAND_DISPLAY:-}\"; " +
            // russh 收到 global-request 成功响应时，远端 Unix listener 可能仍在创建；
            // 等待 socket 出现，避免 waypipe server 因一次启动竞态立即退出。
            "for i in \$(seq 1 40); do [ -S ${shellQuote(socket)} ] && break; sleep 0.05; done; " +
            "test -S ${shellQuote(socket)}; sleep 0.5; " +
            "exec waypipe --socket ${shellQuote(socket)} server -- $commandLine"
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun JSONArray.toCommand(): List<String> = List(length()) { getString(it) }.also {
        require(it.isNotEmpty()) { "远端图形命令不能为空" }
    }

    private companion object {
        const val TAG = "SshRemoteWayland"
    }
}
