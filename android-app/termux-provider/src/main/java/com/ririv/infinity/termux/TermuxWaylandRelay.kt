package com.ririv.infinity.termux

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Relays one authenticated loopback byte stream to an app-private Unix socket. */
internal class TermuxWaylandRelay private constructor(
    val port: Int,
    val token: String,
    private val serverSocket: ServerSocket,
    private val acceptThread: Thread,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    @Volatile private var tcpSocket: Socket? = null
    @Volatile private var unixSocket: LocalSocket? = null

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        serverSocket.close()
        tcpSocket?.close()
        unixSocket?.close()
        acceptThread.interrupt()
    }

    private fun accept(wireSocketPath: String) {
        try {
            val tcp = serverSocket.accept().also { tcpSocket = it }
            tcp.soTimeout = AUTHENTICATION_TIMEOUT_MILLIS
            val suppliedToken = TermuxAuthenticatedLoopback.readAuthenticationLine(
                tcp.getInputStream(),
            )
            check(suppliedToken == token) { "Termux Wayland 通道认证失败" }
            tcp.soTimeout = 0

            val unix = LocalSocket().also { unixSocket = it }
            unix.connect(
                LocalSocketAddress(
                    wireSocketPath,
                    LocalSocketAddress.Namespace.FILESYSTEM,
                ),
            )
            serverSocket.close()
            startPump("termux-wayland-to-compositor", tcp.getInputStream(), unix.outputStream)
            startPump("termux-wayland-to-termux", unix.inputStream, tcp.getOutputStream())
        } catch (error: Exception) {
            if (!closed.get()) {
                Log.e(TAG, "Termux Wayland 转发失败 type=${error.javaClass.simpleName}")
                close()
            }
        }
    }

    private fun startPump(name: String, input: InputStream, output: java.io.OutputStream) {
        Thread({
            try {
                input.copyTo(output)
                output.flush()
            } catch (error: Exception) {
                if (!closed.get()) Log.i(TAG, "$name 已结束 type=${error.javaClass.simpleName}")
            } finally {
                close()
            }
        }, name).apply {
            isDaemon = true
            start()
        }
    }

    companion object {
        fun start(wireSocketPath: String): TermuxWaylandRelay {
            require(wireSocketPath.isNotBlank()) { "wireSocketPath 不能为空" }
            val listener = TermuxAuthenticatedLoopback.listen()
            val token = listener.token
            val serverSocket = listener.serverSocket
            lateinit var relay: TermuxWaylandRelay
            val acceptThread = Thread(
                { relay.accept(wireSocketPath) },
                "termux-wayland-accept",
            ).apply { isDaemon = true }
            relay = TermuxWaylandRelay(
                port = listener.port,
                token = token,
                serverSocket = serverSocket,
                acceptThread = acceptThread,
            )
            acceptThread.start()
            return relay
        }

        private const val TAG = "TermuxWaylandRelay"
        private const val AUTHENTICATION_TIMEOUT_MILLIS = 5_000
    }
}
