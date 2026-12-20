package com.ririv.infinity.displaypane

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.annotation.MainThread
import com.ririv.infinity.browserdriver.BrowserSessionId

/** Owns page and driver lifetimes inside the browser process. */
@MainThread
class BrowserProcessPages(context: Context, private val onClosed: (BrowserSessionId) -> Unit = {}) : AutoCloseable {
    private val application = context.applicationContext
    private data class Binding(val token: Any, val page: RetainedBrowserPage, val close: () -> Unit)
    private val sessions = mutableMapOf<BrowserSessionId, Binding>()
    private var closed = false

    fun open(id: BrowserSessionId, size: Size, socket: ParcelFileDescriptor) {
        val page = try {
            check(!closed) { "浏览器进程页面容器已关闭" }
            check(id !in sessions) { "浏览器会话已经绑定：${id.value}" }
            RetainedBrowserPage(application, id, null, size)
        } catch (error: Exception) {
            try { socket.close() } catch (cleanup: Exception) { error.addSuppressed(cleanup) }
            throw error
        }
        val token = Any()
        val transport = BrowserDriverSocketTransport(socket) {
            // socket 的断线通知异步到达，不能关闭同会话后来创建的新页面。
            if (sessions[id]?.token === token) close(id)
        }
        val driver = try {
            page.driverTarget.attachSession(transport, id.value)
        } catch (error: Exception) {
            transport.close()
            try { page.close() } catch (cleanup: Exception) { error.addSuppressed(cleanup) }
            throw error
        }
        sessions[id] = Binding(token, page) {
            try { driver.close() } finally {
                transport.close()
                page.close()
            }
        }
    }

    fun page(id: BrowserSessionId): RetainedBrowserPage =
        checkNotNull(sessions[id]) { "浏览器会话未绑定：${id.value}" }.page

    fun findPage(id: BrowserSessionId): RetainedBrowserPage? = sessions[id]?.page

    fun close(id: BrowserSessionId) {
        val session = sessions.remove(id) ?: return
        try { session.close() } finally { onClosed(id) }
    }

    override fun close() {
        if (closed) return
        closed = true
        var failure: Exception? = null
        for (id in sessions.keys.toList()) {
            try { close(id) } catch (error: Exception) {
                val previous = failure
                if (previous == null) failure = error else previous.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}
