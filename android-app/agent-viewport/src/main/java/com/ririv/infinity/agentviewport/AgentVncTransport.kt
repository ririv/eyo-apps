package com.ririv.infinity.agentviewport

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

class AgentVncMacLogin(val username: String, val password: String)

sealed interface AgentVncTransport : AutoCloseable {
    data object Direct : AgentVncTransport {
        override fun close() = Unit
    }

    class Ssh(
        val socketPath: String,
        internal val macLogin: () -> AgentVncMacLogin? = { null },
        private val release: () -> Unit,
    ) : AgentVncTransport {
        override fun close() = release()
    }
}

internal data class VncAuthenticationOffer(
    val authentication: AgentVncAuthentication,
    val offersMacDesktop: Boolean,
)

internal fun AgentVncTransport.inspect(target: AgentVncTarget): VncAuthenticationOffer = when (this) {
    AgentVncTransport.Direct -> Socket().use { socket ->
        socket.connect(InetSocketAddress(target.host, target.port), 5_000)
        socket.soTimeout = 5_000
        readOffer(socket.getInputStream().let(::DataInputStream), socket.getOutputStream(), target.authentication)
    }
    is AgentVncTransport.Ssh -> LocalSocket().use { socket ->
        socket.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
        socket.soTimeout = 5_000
        readOffer(socket.inputStream.let(::DataInputStream), socket.outputStream, target.authentication)
    }
}

private fun readOffer(
    input: DataInputStream, output: OutputStream, requested: AgentVncAuthentication,
): VncAuthenticationOffer {
    val banner = ByteArray(12)
    input.readFully(banner)
    val version = banner.decodeToString()
    val apple = version == "RFB 003.889\n"
    check(apple || version == "RFB 003.008\n") { "VNC 服务端未提供受支持的协议版本" }
    output.write("RFB 003.008\n".encodeToByteArray())
    output.flush()
    val methods = ByteArray(input.readUnsignedByte())
    input.readFully(methods)
    val actual = when (requested) {
        AgentVncAuthentication.AUTO -> when {
            apple && 30.toByte() in methods -> AgentVncAuthentication.MAC_ACCOUNT
            2.toByte() in methods -> AgentVncAuthentication.VNC_PASSWORD
            30.toByte() in methods -> AgentVncAuthentication.MAC_ACCOUNT
            else -> error("VNC 服务端未提供受支持的认证方式")
        }
        AgentVncAuthentication.MAC_ACCOUNT -> {
            check(30.toByte() in methods) { "VNC 服务端未提供 Mac 账号认证" }
            requested
        }
        AgentVncAuthentication.VNC_PASSWORD -> {
            check(2.toByte() in methods) { "VNC 服务端未提供 VNC 密码认证" }
            requested
        }
    }
    return VncAuthenticationOffer(actual, apple && actual == AgentVncAuthentication.MAC_ACCOUNT)
}
