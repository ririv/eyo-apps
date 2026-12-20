package com.ririv.infinity.webviewhost

import android.content.Context
import android.content.res.Configuration
import android.webkit.WebView
import android.view.ViewGroup
import android.widget.FrameLayout

/** WebView 的稳定身份不取决于它当前是否被嵌入原生浮窗。 */
class WebUiHostFrame(context: Context) : FrameLayout(context) {
    internal val textInput = NativeTextInput()
    internal var liveWebView: WebView? = null
        private set
    var webView: WebView
        get() = checkNotNull(liveWebView) { "WebView is no longer available" }
        internal set(value) { liveWebView = value }

    internal var configurationChanged: ((Configuration) -> Unit)? = null
    private val releaseListeners = mutableSetOf<() -> Unit>()

    internal fun onWebViewRelease(listener: () -> Unit): AutoCloseable {
        checkNotNull(liveWebView)
        releaseListeners.add(listener)
        return AutoCloseable { releaseListeners.remove(listener) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configurationChanged?.invoke(newConfig)
    }

    internal fun releaseWebView() {
        textInput.dismiss()
        configurationChanged = null
        val view = liveWebView ?: return
        // 必须先释放保活容器，不能在旧 WebView 销毁后再次把它搬回 Activity。
        releaseListeners.toList().forEach { it() }
        releaseListeners.clear()
        liveWebView = null
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}
