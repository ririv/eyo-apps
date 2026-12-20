package com.ririv.infinity.androidprivilege

import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** A piped command owned by one privileged service lease. */
internal class PrivilegedCommandProcess(private val process: Process) : Closeable {
    sealed interface Poll {
        data class Running(val stdout: ByteArray, val stderr: ByteArray) : Poll
        data class Completed(val stdout: ByteArray, val stderr: ByteArray, val exitCode: Int) : Poll
        data class Failed(val message: String) : Poll
    }

    private val closed = AtomicBoolean(false)
    init { process.outputStream.close() }
    private val stdout = OutputPipe(process.inputStream)
    private val stderr = OutputPipe(process.errorStream)

    @Synchronized
    fun poll(): Poll {
        check(!closed.get()) { "Android Shell 进程已关闭" }
        // 先读结束标记再排空队列，避免把刚写入的最后一段输出丢掉。
        val stdoutEnd = stdout.end
        val stderrEnd = stderr.end
        val out = stdout.drain()
        val err = stderr.drain()
        (stdoutEnd as? End.Failed ?: stderrEnd as? End.Failed)?.let { return Poll.Failed(it.message) }
        if (!process.isAlive && stdoutEnd == End.Eof && stderrEnd == End.Eof) {
            return Poll.Completed(out, err, process.exitValue())
        }
        return Poll.Running(out, err)
    }

    fun terminate() {
        if (process.isAlive) process.destroyForcibly()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            terminate()
        } finally {
            try {
                stdout.close()
            } finally {
                stderr.close()
            }
        }
    }

    private sealed interface End {
        data object Eof : End
        data class Failed(val message: String) : End
    }

    private class OutputPipe(private val input: InputStream) : Closeable {
        // 有界队列通过背压保留原始字节，不因 Binder 分块转换或截断输出。
        private val queue = ArrayBlockingQueue<ByteArray>(8)
        @Volatile var end: End? = null
            private set
        private val worker = thread(name = "Infinity Android Shell output", isDaemon = true) {
            try {
                val buffer = ByteArray(8192)
                input.use {
                    while (true) {
                        val count = it.read(buffer)
                        if (count < 0) break
                        if (count > 0) queue.put(buffer.copyOf(count))
                    }
                }
                end = End.Eof
            } catch (_: InterruptedException) {
                end = End.Failed("Android Shell 输出已中断")
                Thread.currentThread().interrupt()
            } catch (_: java.io.IOException) {
                end = End.Failed("无法读取 Android Shell 输出")
            }
        }

        fun drain(): ByteArray {
            val chunks = ArrayList<ByteArray>(8)
            queue.drainTo(chunks)
            val bytes = ByteArray(chunks.sumOf { it.size })
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(bytes, offset)
                offset += chunk.size
            }
            return bytes
        }

        override fun close() {
            worker.interrupt()
            input.close()
        }
    }

}
