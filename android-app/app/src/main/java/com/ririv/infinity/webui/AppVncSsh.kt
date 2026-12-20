package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.agentviewport.AgentVncMacLogin
import com.ririv.infinity.agentviewport.AgentVncRoute
import com.ririv.infinity.agentviewport.AgentVncTarget
import com.ririv.infinity.agentviewport.AgentVncTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.infinity_app_host.CodexEngine
import java.nio.file.Files

/** Owns the app-private socket exposed to the native VNC client for an SSH channel. */
internal class AppVncSsh(private val context: Context, private val engine: () -> CodexEngine?) {
    suspend fun open(target: AgentVncTarget): AgentVncTransport = when (val route = target.route) {
        AgentVncRoute.Direct -> AgentVncTransport.Direct
        is AgentVncRoute.Ssh -> {
            val host = checkNotNull(engine()) { "SSH 执行引擎尚未启动" }
            val directory = withContext(Dispatchers.IO) {
                Files.createTempDirectory(context.cacheDir.toPath(), "vnc-").toFile()
            }
            val socket = directory.resolve("s")
            try {
                val forward = host.startSshTcpForward(route.environmentId, target.host, target.port.toUShort(), socket.path)
                AgentVncTransport.Ssh(socket.path, macLogin = {
                    forward.macScreenSharingCredentials()?.let { AgentVncMacLogin(it.username, it.password) }
                }) {
                    forward.destroy()
                    directory.delete()
                }
            } catch (error: Throwable) {
                directory.delete()
                throw error
            }
        }
    }
}
