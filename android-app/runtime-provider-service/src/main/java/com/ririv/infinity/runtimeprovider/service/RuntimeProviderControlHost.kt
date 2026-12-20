package com.ririv.infinity.runtimeprovider.service

import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderIncomingRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderWireCodec
import java.io.BufferedReader
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

fun interface RuntimeProviderControlHandler {
    fun handle(
        caller: RuntimeProviderCaller,
        request: RuntimeProviderIncomingRequest,
    ): RuntimeProviderCallResult
}

/** 每个 Binder 连接拥有一个顺序读取、可并发处理请求的持久控制会话。 */
class RuntimeProviderControlHost(
    private val handler: RuntimeProviderControlHandler,
    private val errorSink: (String) -> Unit = {},
    private val executor: ExecutorService = Executors.newCachedThreadPool(),
) : RuntimeProviderControlChannelAcceptor, Closeable {
    private val nextSessionId = AtomicLong(1)
    private val sessions = ConcurrentHashMap<Long, ControlSession>()

    override fun accept(caller: RuntimeProviderCaller, providerEndpoint: ParcelFileDescriptor) {
        val id = nextSessionId.getAndIncrement()
        val session = ControlSession(caller, providerEndpoint)
        sessions[id] = session
        executor.execute {
            try {
                session.run()
            } catch (error: Throwable) {
                errorSink("Runtime Provider 控制会话失败：${error.message}")
            } finally {
                sessions.remove(id)?.close()
            }
        }
    }

    override fun close() {
        val active = sessions.values.toList()
        sessions.clear()
        active.forEach(ControlSession::close)
        executor.shutdownNow()
    }

    private inner class ControlSession(
        private val caller: RuntimeProviderCaller,
        private val endpoint: ParcelFileDescriptor,
    ) : Closeable {
        private val input = FileInputStream(endpoint.fileDescriptor)
        private val output = FileOutputStream(endpoint.fileDescriptor)
        private val writeLock = Any()

        fun run() {
            BufferedReader(input.reader(StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: return
                    val request = RuntimeProviderWireCodec.decodeRequest(line)
                    executor.execute {
                        val result = try {
                            handler.handle(caller, request)
                        } catch (error: Throwable) {
                            RuntimeProviderCallResult.Failure(
                                code = -32603,
                                message = error.message ?: "Runtime Provider 内部错误",
                                dataJson = null,
                            )
                        }
                        val response = RuntimeProviderWireCodec.encodeResponse(request.id, result)
                        try {
                            synchronized(writeLock) {
                                output.write(response.toByteArray(StandardCharsets.UTF_8))
                                output.flush()
                            }
                        } catch (error: IOException) {
                            errorSink("Runtime Provider 控制响应写入失败：${error.message}")
                            close()
                        }
                    }
                }
            }
        }

        override fun close() {
            runCatching { endpoint.close() }
        }
    }
}
