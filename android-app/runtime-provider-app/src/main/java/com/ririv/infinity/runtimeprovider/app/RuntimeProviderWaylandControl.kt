package com.ririv.infinity.runtimeprovider.app

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderCaller
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderWaylandClientRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal const val PROVIDER_WAYLAND_DISPLAY = "infinity-provider"
private const val CHANNEL_ATTACHED = 1

internal class RuntimeProviderWaylandControlFactory(
    private val socketDirectory: File,
    private val registry: RuntimeProviderWaylandClientRegistry,
) : AutoCloseable {
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val leases = mutableSetOf<Lease>()
    private val lock = Any()

    fun open(caller: RuntimeProviderCaller): Lease {
        socketDirectory.mkdirs()
        // Unix domain socket 路径有固定长度上限；应用私有目录已经提供访问隔离。
        val socketFile = socketDirectory.resolve(UUID.randomUUID().toString().replace("-", "").take(16))
        val boundSocket = LocalSocket()
        boundSocket.bind(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
        val lease = Lease(caller, socketFile, boundSocket, LocalServerSocket(boundSocket.fileDescriptor))
        synchronized(lock) { leases += lease }
        lease.start()
        return lease
    }

    override fun close() {
        val active = synchronized(lock) { leases.toList().also { leases.clear() } }
        active.forEach(Lease::close)
        executor.shutdownNow()
    }

    inner class Lease internal constructor(
        private val caller: RuntimeProviderCaller,
        private val socketFile: File,
        private val boundSocket: LocalSocket,
        private val serverSocket: LocalServerSocket,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        val path: String get() = socketFile.absolutePath

        internal fun start() {
            executor.execute {
                while (!closed.get()) {
                    val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                    executor.execute { handle(socket) }
                }
            }
        }

        private fun handle(socket: LocalSocket) {
            socket.use { connection ->
                val threadId = connection.inputStream.bufferedReader().readLine()
                    ?.takeIf { it.isNotBlank() && it.length <= MAX_THREAD_ID_LENGTH }
                val descriptor = threadId?.let { id ->
                    runCatching { registry.openClientChannel(caller, id) }.getOrNull()
                }
                if (descriptor == null) {
                    connection.outputStream.write(NO_CHANNEL)
                    connection.outputStream.flush()
                    return
                }
                descriptor.use(connection::sendWaylandDescriptor)
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            synchronized(lock) { leases -= this }
            runCatching { serverSocket.close() }
            runCatching { boundSocket.close() }
            socketFile.delete()
        }
    }

    private companion object {
        const val MAX_THREAD_ID_LENGTH = 128
        const val NO_CHANNEL = 0
    }
}

internal fun LocalSocket.sendWaylandDescriptor(channel: ParcelFileDescriptor) {
    setFileDescriptorsForSend(arrayOf(channel.fileDescriptor))
    try {
        outputStream.write(CHANNEL_ATTACHED)
        outputStream.flush()
    } finally {
        setFileDescriptorsForSend(null)
    }
}
