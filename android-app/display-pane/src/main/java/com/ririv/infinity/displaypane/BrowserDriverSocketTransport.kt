package com.ririv.infinity.displaypane

import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.MainThread
import com.ririv.infinity.browserdriver.DriverSessionTransport
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Carries driver session packets on a private socket passed through Binder. */
class BrowserDriverSocketTransport(
    private val socket: ParcelFileDescriptor,
    private val onDisconnected: (Disconnect) -> Unit,
) : DriverSessionTransport {
    sealed interface Disconnect {
        data object PeerClosed : Disconnect
        data class ReadFailed(val cause: IOException) : Disconnect
        data class WriteFailed(val cause: IOException) : Disconnect
    }

    private enum class State { OPEN, FLUSHING, CLOSED }
    private sealed interface Outgoing {
        data class Packet(val message: String) : Outgoing
        data object Finish : Outgoing
    }

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val outgoing = LinkedBlockingQueue<Outgoing>()
    private var state = State.OPEN
    private var reading = false
    private var incoming: ((String) -> Unit)? = null

    init { thread(name = "browser-session-write", block = ::writePackets) }

    override fun send(message: String) {
        synchronized(lock) {
            // 断开由 onDisconnected 报告并结束待处理请求；可能已有主线程命令排在通知前。
            if (state != State.OPEN) return
            outgoing.add(Outgoing.Packet(message))
        }
    }

    @MainThread
    override fun setIncomingMessageHandler(handler: ((String) -> Unit)?) {
        incoming = handler
        val start = synchronized(lock) {
            if (handler == null || reading || state != State.OPEN) false
            else { reading = true; true }
        }
        if (start) thread(name = "browser-session-read", block = ::readPackets)
    }

    override fun close() {
        synchronized(lock) {
            if (state != State.OPEN) return
            state = State.FLUSHING
            // 驱动先发送 close 帧再关闭传输；让写端发送完已排队的帧。
            outgoing.add(Outgoing.Finish)
        }
    }

    private fun readPackets() {
        val reader = DataInputStream(BufferedInputStream(ParcelFileDescriptor.AutoCloseInputStream(socket)))
        try {
            while (true) {
                val first = reader.read()
                if (first == -1) break
                val size = (first shl 24) or (reader.readUnsignedByte() shl 16) or reader.readUnsignedShort()
                if (size < 0) throw IOException("浏览器驱动帧长度无效：$size")
                val bytes = ByteArray(size)
                reader.readFully(bytes)
                val message = bytes.toString(Charsets.UTF_8)
                main.post { incoming?.invoke(message) }
            }
            finish(Disconnect.PeerClosed)
        } catch (error: EOFException) {
            finish(Disconnect.ReadFailed(IOException("浏览器驱动帧未读完整", error)))
        } catch (error: IOException) {
            finish(Disconnect.ReadFailed(error))
        }
    }

    private fun writePackets() {
        val writer = DataOutputStream(BufferedOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(socket)))
        try {
            while (true) {
                when (val packet = outgoing.take()) {
                    is Outgoing.Packet -> {
                        val bytes = packet.message.toByteArray(Charsets.UTF_8)
                        writer.writeInt(bytes.size)
                        writer.write(bytes)
                        writer.flush()
                    }
                    Outgoing.Finish -> break
                }
            }
            finish(null)
        } catch (error: IOException) {
            finish(Disconnect.WriteFailed(error))
        }
    }

    private fun finish(disconnect: Disconnect?) {
        val reportDisconnect = synchronized(lock) {
            if (state == State.CLOSED) return
            val report = state == State.OPEN || disconnect is Disconnect.WriteFailed
            state = State.CLOSED
            outgoing.clear()
            outgoing.add(Outgoing.Finish)
            report
        }
        // close(fd) 本身不能唤醒另一个线程已经阻塞的读或写。
        var releaseError: IOException? = null
        try {
            Os.shutdown(socket.fileDescriptor, OsConstants.SHUT_RDWR)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.ENOTCONN) {
                releaseError = IOException("无法结束浏览器驱动 socket", error)
            }
        } finally {
            try {
                socket.close()
            } catch (error: IOException) {
                val previous = releaseError
                if (previous == null) releaseError = error else previous.addSuppressed(error)
            }
        }
        val event = if (reportDisconnect && disconnect != null) disconnect else releaseError?.let { Disconnect.ReadFailed(it) }
        if (event != null) main.post { onDisconnected(event) }
    }
}
