package com.ririv.infinity.localadb

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** 一条已授权连接内的双向进程流；超时只关闭该流，不重放输入。 */
class LocalAdbProcess internal constructor(
    private val input: InputStream,
    private val output: OutputStream,
    private val timer: ScheduledExecutorService,
    private val release: () -> Unit,
) : Closeable {
    private val closed = AtomicBoolean(false)
    fun <T> request(timeoutMs: Long, block: (InputStream, OutputStream) -> T): T {
        check(!closed.get()) { "ADB 实时进程已关闭" }
        val expired = AtomicBoolean(false)
        val timeout = timer.schedule({ expired.set(true); close() }, timeoutMs, TimeUnit.MILLISECONDS)
        try {
            val result = block(input, output)
            if (expired.get()) throw TimeoutException("ADB 实时输入响应超时，手势已取消")
            return result
        }
        catch (error: Exception) {
            if (expired.get()) throw TimeoutException("ADB 实时输入响应超时，手势已取消")
            throw error
        } finally { timeout.cancel(false) }
    }
    override fun close() { if (closed.compareAndSet(false, true)) release() }
}
