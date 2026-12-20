package com.ririv.infinity.termux

import android.util.Log
import com.ririv.infinity.agentviewport.AgentDisplayId
import com.ririv.infinity.agentviewport.AgentDisplayProcessId
import com.ririv.infinity.agentviewport.AgentDisplayWindowId
import com.ririv.infinity.agentviewport.AgentDisplayWindowOwner
import com.ririv.infinity.agentviewport.AgentDisplayWindowRegistry
import com.ririv.infinity.agentviewport.AgentDisplayWindowSnapshot
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Receives complete X11 window inventories from one Termux display session. */
internal class TermuxX11WindowEventServer private constructor(
    val port: Int,
    val token: String,
    private val displayId: AgentDisplayId,
    private val windowRegistry: AgentDisplayWindowRegistry,
    private val serverSocket: ServerSocket,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val connected = CountDownLatch(1)
    private val connectionFailure = AtomicReference<Throwable?>()
    @Volatile private var socket: Socket? = null
    private val acceptThread = Thread(::accept, "termux-x11-window-events").apply {
        isDaemon = true
        start()
    }

    fun awaitConnected(timeoutMillis: Long) {
        check(connected.await(timeoutMillis, TimeUnit.MILLISECONDS)) {
            "等待 Termux X11 窗口事件通道超时"
        }
        requireHealthy()
    }

    fun requireHealthy() {
        check(!closed.get()) { "Termux X11 窗口事件通道已经关闭" }
        connectionFailure.get()?.let { error ->
            throw IllegalStateException("Termux X11 窗口事件通道不可用", error)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        serverSocket.close()
        socket?.close()
        acceptThread.interrupt()
        windowRegistry.replaceDisplayWindows(displayId, emptyList())
    }

    private fun accept() {
        try {
            val client = serverSocket.accept().also { socket = it }
            client.soTimeout = AUTHENTICATION_TIMEOUT_MILLIS
            val suppliedToken = TermuxAuthenticatedLoopback.readAuthenticationLine(
                client.getInputStream(),
            )
            check(suppliedToken == token) { "Termux X11 窗口事件通道认证失败" }
            client.soTimeout = 0
            serverSocket.close()
            connected.countDown()

            client.getInputStream().bufferedReader().use { reader ->
                while (!closed.get()) {
                    val events = TermuxX11WindowEventProtocol.readSnapshot(reader) ?: break
                    windowRegistry.replaceDisplayWindows(
                        displayId = displayId,
                        windows = events.map(::toSnapshot),
                    )
                }
            }
            if (!closed.get()) error("Termux X11 窗口事件流提前结束")
        } catch (error: Exception) {
            connectionFailure.compareAndSet(null, error)
            connected.countDown()
            if (!closed.get()) {
                Log.e(TAG, "Termux X11 窗口事件通道失败 type=${error.javaClass.simpleName}")
                windowRegistry.replaceDisplayWindows(displayId, emptyList())
            }
        }
    }

    private fun toSnapshot(event: TermuxX11WindowEvent): AgentDisplayWindowSnapshot =
        AgentDisplayWindowSnapshot(
            id = AgentDisplayWindowId.X11(event.windowId),
            owner = AgentDisplayWindowOwner.Thread(
                AgentViewportThreadId(event.ownerThreadId),
            ),
            processId = AgentDisplayProcessId(event.processId),
            platformPid = event.platformPid,
            title = event.title,
        )

    companion object {
        fun start(
            displayId: AgentDisplayId,
            windowRegistry: AgentDisplayWindowRegistry,
        ): TermuxX11WindowEventServer {
            val listener = TermuxAuthenticatedLoopback.listen()
            return TermuxX11WindowEventServer(
                port = listener.port,
                token = listener.token,
                displayId = displayId,
                windowRegistry = windowRegistry,
                serverSocket = listener.serverSocket,
            )
        }

        private const val TAG = "TermuxX11WindowEvents"
        private const val AUTHENTICATION_TIMEOUT_MILLIS = 5_000
    }
}
