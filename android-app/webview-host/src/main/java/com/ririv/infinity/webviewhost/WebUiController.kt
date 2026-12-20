package com.ririv.infinity.webviewhost

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.annotation.MainThread
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/**
 * 通用的 WebView 控制器，封装了标准的 WebMessagePort (agent-port) 通信逻辑。
 */
abstract class WebUiController {
    companion object {
        private const val TAG = "WebUiController"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val attachment = AtomicReference<WebMessageAttachment<WebView, WebMessagePort>>(
        WebMessageAttachment.Detached
    )

    /** 当前端口所属的 View；页面换代后不再返回原 View。 */
    @MainThread
    protected fun attachedWebView(): WebView? =
        (attachment.get() as? WebMessageAttachment.Attached)?.target

    /** 只修改已接入桥接的应用文档，不重载页面，也不向外部页面注入脚本。 */
    @MainThread
    protected fun navigateAttachedDocumentHash(hash: String): Boolean {
        val target = attachedWebView() ?: return false
        target.evaluateJavascript("window.location.hash = ${JSONObject.quote(hash)};") {}
        return true
    }

    /**
     * 子类重写此 method 来处理来自 Web 的消息。
     * 默认在主线程回调，如果需要 CPU 密集型操作请自行切换协程。
     */
    @MainThread
    abstract fun onMessage(message: String)

    /**
     * 业务层调用此方法向 Web 发送消息。
     * 自动处理线程切换和端口状态检查。
     */
    fun postMessage(message: String) = postMessage(message, null)

    protected enum class PortPostResult {
        Posted, Detached, StaleAttachment, QueueRejected, PostFailed,
    }

    /** 只观察宿主发送结果；Posted 不代表页面已经处理消息。 */
    protected fun postMessage(message: String, observe: ((PortPostResult) -> Unit)?) {
        val pending = attachment.get() as? WebMessageAttachment.Attached
        if (pending == null) {
            observe?.invoke(PortPostResult.Detached)
            return
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            postIfCurrent(pending, message, observe)
        } else if (!mainHandler.post { postIfCurrent(pending, message, observe) }) {
            observe?.invoke(PortPostResult.QueueRejected)
        }
    }

    private fun postIfCurrent(
        pending: WebMessageAttachment.Attached<WebView, WebMessagePort>,
        message: String,
        observe: ((PortPostResult) -> Unit)?,
    ) {
        val port = attachment.get().portIfCurrent(pending)
        if (port == null) {
            observe?.invoke(PortPostResult.StaleAttachment)
            return
        }
        try {
            port.postMessage(WebMessage(message))
        } catch (error: RuntimeException) {
            observe?.invoke(PortPostResult.PostFailed)
            throw error
        }
        observe?.invoke(PortPostResult.Posted)
    }

    /**
     * 建立端口桥接（通常在 onPageFinished 调用）。
     */
    @MainThread
    fun attach(webView: WebView, origin: String) {
        if (!attachment.get().requiresAttachment(webView, origin)) {
            Log.d(TAG, "reuse web message port, origin=$origin url=${webView.url}")
            return
        }
        Log.d(TAG, "attach web message port, origin=$origin url=${webView.url}")
        detach()
        val channel = webView.createWebMessageChannel()
        val localPort = channel[0]
        val remotePort = channel[1]
        val attached = WebMessageAttachment.Attached(webView, origin, localPort)

        localPort.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                // 旧文档／旧渲染器排队的消息不能在新页面连接后继续执行。
                if (attachment.get() !== attached) return
                Log.d(TAG, "message received from web length=${message.data?.length ?: 0}")
                message.data?.let { onMessage(it) }
            }
        })

        // 发送标准的 agent-port 握手消息
        webView.postWebMessage(
            WebMessage("agent-port", arrayOf(remotePort)),
            Uri.parse(origin)
        )

        Log.d(TAG, "agent-port posted to web origin=$origin")
        attachment.set(attached)
        onAttached()
    }

    /**
     * 断开端口连接（通常在 onPageStarted 或销毁时调用）。
     */
    @MainThread
    fun detach() {
        Log.d(TAG, "detach web message port")
        val detached = attachment.getAndSet(WebMessageAttachment.Detached)
        if (detached is WebMessageAttachment.Attached) {
            detached.port.close()
        }
        onDetached()
    }

    /**
     * 可选的钩子：当通信管道建立时触发。
     */
    protected open fun onAttached() {}

    /**
     * 可选的钩子：当通信管道断开时触发。
     */
    protected open fun onDetached() {}

    /**
     * 可选的资源拦截钩子。
     * 返回非空值时，宿主将直接把资源响应交给 WebView。
     */
    open fun interceptRequest(uri: Uri, request: WebResourceRequest? = null): WebResourceResponse? = null
}
