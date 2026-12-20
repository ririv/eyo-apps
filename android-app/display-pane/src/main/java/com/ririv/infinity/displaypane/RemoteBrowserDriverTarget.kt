package com.ririv.infinity.displaypane

import android.os.ParcelFileDescriptor
import androidx.annotation.MainThread
import com.ririv.infinity.browserdriver.DriverSessionTarget
import com.ririv.infinity.browserdriver.DriverSessionTransport
import org.json.JSONObject

/** Bridges an existing Agent driver session to a browser hosted in another process. */
@MainThread
class RemoteBrowserDriverTarget(
    private val handOff: (sessionId: String, endpoint: ParcelFileDescriptor) -> Unit,
) : DriverSessionTarget {
    override fun attachSession(transport: DriverSessionTransport, sessionId: String?): AutoCloseable {
        val id = requireNotNull(sessionId) { "跨进程浏览器驱动必须绑定会话" }
        var attached = true

        fun disconnect(reason: String) {
            if (!attached) return
            transport.send(JSONObject().put("type", "agent_tool_session_close")
                .put("session_id", id).put("message", reason).toString())
            transport.close()
        }

        val endpoints = try {
            ParcelFileDescriptor.createSocketPair()
        } catch (error: Exception) {
            disconnect("无法创建浏览器驱动通道：${error.message}")
            return AutoCloseable { }
        }
        val channel = BrowserDriverSocketTransport(endpoints[0]) { event ->
            val message = when (event) {
                BrowserDriverSocketTransport.Disconnect.PeerClosed -> "浏览器进程已断开"
                is BrowserDriverSocketTransport.Disconnect.ReadFailed -> "接收浏览器驱动消息失败：${event.cause.message}"
                is BrowserDriverSocketTransport.Disconnect.WriteFailed -> "发送浏览器驱动消息失败：${event.cause.message}"
            }
            disconnect(message)
        }
        val binding = AutoCloseable {
            attached = false
            transport.setIncomingMessageHandler(null)
            channel.setIncomingMessageHandler(null)
            channel.close()
        }
        transport.setIncomingMessageHandler(channel::send)
        channel.setIncomingMessageHandler(transport::send)
        try {
            // 调用方同步交接所有权，而不等远端浏览器启动或执行。
            endpoints[1].use { handOff(id, it) }
        } catch (error: Exception) {
            disconnect("无法连接浏览器进程：${error.message}")
            binding.close()
        }
        return binding
    }
}
