package com.ririv.infinity.runtimeprovider.client

import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderWireCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 独立于 Binder、SSH 与 stdio 的双工控制传输。 */
interface RuntimeProviderTransport : Closeable {
    val input: InputStream
    val output: OutputStream
}

/**
 * Maintains request correlation and terminal state for one Provider control channel.
 *
 * 图形字节流和 PTY 字节流不能经过本类；它们由独立数据通道承载。
 */
class RuntimeProviderControlSession(
    private val transport: RuntimeProviderTransport,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nextRequestId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<RuntimeProviderCallResult>>()
    private val stateLock = Any()
    private val writeLock = Any()
    private var state: State = State.Open

    init {
        scope.launch { readResponses() }
    }

    suspend fun request(request: RuntimeProviderRequest): RuntimeProviderCallResult {
        val id = nextRequestId.getAndIncrement()
        val response = CompletableDeferred<RuntimeProviderCallResult>()
        synchronized(stateLock) {
            when (val current = state) {
                State.Open -> check(pending.putIfAbsent(id, response) == null)
                is State.Terminated -> throw current.cause
            }
        }
        try {
            val line = RuntimeProviderWireCodec.encodeRequest(id, request)
            synchronized(writeLock) {
                OutputStreamWriter(transport.output, StandardCharsets.UTF_8).apply {
                    write(line)
                    flush()
                }
            }
        } catch (error: Throwable) {
            pending.remove(id, response)
            terminate(error)
            throw error
        }
        return response.await()
    }

    override fun close() {
        terminate(IllegalStateException("Runtime Provider 控制会话已经关闭"))
    }

    private fun readResponses() {
        try {
            BufferedReader(transport.input.reader(StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine()
                        ?: throw IllegalStateException("Runtime Provider 控制通道已经结束")
                    acceptResponse(line)
                }
            }
        } catch (error: Throwable) {
            terminate(error)
        }
    }

    private fun acceptResponse(line: String) {
        val incoming = RuntimeProviderWireCodec.decodeResponse(line)
        val response = pending.remove(incoming.id)
            ?: throw IllegalStateException("Runtime Provider 返回了未知请求：${incoming.id}")
        response.complete(incoming.result)
    }

    private fun terminate(cause: Throwable) {
        val requests = synchronized(stateLock) {
            when (state) {
                State.Open -> {
                    state = State.Terminated(cause)
                    pending.values.toList().also { pending.clear() }
                }
                is State.Terminated -> return
            }
        }
        requests.forEach { it.completeExceptionally(cause) }
        runCatching { transport.close() }
        scope.cancel()
    }

    private sealed interface State {
        data object Open : State
        data class Terminated(val cause: Throwable) : State
    }
}
