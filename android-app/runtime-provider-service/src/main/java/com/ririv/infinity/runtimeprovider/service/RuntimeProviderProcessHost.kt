package com.ririv.infinity.runtimeprovider.service

import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

fun interface RuntimeProviderProcessLauncher {
    /** 为一个客户端通道启动独立的 stdio exec-server。 */
    fun launch(caller: RuntimeProviderCaller): LaunchedRuntimeProviderProcess
}

data class LaunchedRuntimeProviderProcess(
    val process: Process,
    val resource: AutoCloseable? = null,
)

/**
 * Hosts provider-owned stdio exec-server processes behind Binder socket pairs.
 *
 * Binder only transports an opaque full-duplex byte stream. This class owns the explicit
 * stdio-to-socket bridge and process lifetime; it does not inspect JSON-RPC messages.
 */
class RuntimeProviderProcessHost(
    private val launcher: RuntimeProviderProcessLauncher,
    private val stderrSink: (String) -> Unit = {},
    private val executor: ExecutorService = Executors.newCachedThreadPool(),
) : RuntimeProviderStreamAcceptor, Closeable {
    private val nextProcessId = AtomicLong(1)
    private val processes = ConcurrentHashMap<Long, HostedProcess>()

    override fun accept(
        caller: RuntimeProviderCaller,
        providerEndpoint: ParcelFileDescriptor,
    ) {
        val launched = try {
            launcher.launch(caller)
        } catch (error: Throwable) {
            providerEndpoint.close()
            throw error
        }
        val process = launched.process
        val processId = nextProcessId.getAndIncrement()
        val hosted = HostedProcess(process, providerEndpoint, launched.resource)
        processes[processId] = hosted

        executor.execute {
            bridge(processId, hosted) {
                // Android 的 Process stdin 可能带缓冲。JSON-RPC 是长连接，不能等待 EOF 才 flush。
                pump(hosted.clientInput, process.outputStream)
                process.outputStream.close()
            }
        }
        executor.execute {
            bridge(processId, hosted) {
                pump(process.inputStream, hosted.clientOutput)
            }
        }
        executor.execute {
            bridge(processId, hosted) {
                process.errorStream.use(::forwardStderr)
            }
        }
        executor.execute {
            try {
                process.waitFor()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                processes.remove(processId)?.close()
            }
        }
    }

    override fun close() {
        val active = processes.values.toList()
        processes.clear()
        active.forEach(HostedProcess::close)
        executor.shutdownNow()
    }

    private fun forwardStderr(input: InputStream) {
        input.bufferedReader().useLines { lines -> lines.forEach(stderrSink) }
    }

    private fun bridge(
        processId: Long,
        hosted: HostedProcess,
        operation: () -> Unit,
    ) {
        try {
            operation()
        } catch (error: IOException) {
            if (!hosted.isClosed) {
                stderrSink("Runtime Provider 字节流桥接失败：${error.message}")
                processes.remove(processId, hosted)
                hosted.close()
            }
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
            output.flush()
        }
    }

    private data class HostedProcess(
        val process: Process,
        val endpoint: ParcelFileDescriptor,
        val resource: AutoCloseable?,
    ) : Closeable {
        private val closed = AtomicBoolean(false)

        // 两个流共享同一个双工 socket fd，并由 endpoint 统一拥有生命周期。
        val clientInput = FileInputStream(endpoint.fileDescriptor)
        val clientOutput = FileOutputStream(endpoint.fileDescriptor)
        val isClosed: Boolean get() = closed.get()

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { endpoint.close() }
            runCatching { process.outputStream.close() }
            if (process.isAlive) process.destroy()
            runCatching { resource?.close() }
        }
    }
}
