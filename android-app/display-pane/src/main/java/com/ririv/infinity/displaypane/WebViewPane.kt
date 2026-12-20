package com.ririv.infinity.displaypane

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.View
import android.webkit.WebView
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.browserdriver.DriverSessionBinder
import com.ririv.infinity.browserdriver.DriverSessionTarget
import com.ririv.infinity.browserdriver.BrowserNativeSurface
import com.ririv.infinity.browserdriver.shell.BrowserShellConfig
import com.ririv.infinity.browserdriver.shell.BrowserShellController
import com.ririv.infinity.browserdriver.shell.BrowserShellHost
import com.ririv.infinity.browserdriver.shell.BrowserShellInputMode
import java.util.concurrent.CopyOnWriteArraySet

enum class WebViewPaneInputMode {
    AGENT,
    COLLABORATION,
}

enum class WebViewPaneLoadingState {
    IDLE,
    LOADING,
    DISCONNECTED,
}

data class WebViewPaneState(
    val url: String,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val loadingState: WebViewPaneLoadingState,
    val siteIcon: android.graphics.Bitmap? = null,
)

sealed interface WebViewPaneCommand {
    data object GoBack : WebViewPaneCommand

    data object GoForward : WebViewPaneCommand

    data object Reload : WebViewPaneCommand

    data object StopLoading : WebViewPaneCommand

    data class Navigate(val address: String) : WebViewPaneCommand {
        init {
            require(address.isNotBlank()) { "地址不能为空" }
        }
    }
}

/**
 * 面向 Agent 视口的浏览器面板。
 *
 * 这里保留 `WebViewPane` 名称，是因为上层 pane 语义仍然是网页视口；
 * 内部实现已经切换到 browser-driver 的浏览器外壳，不再直接承载裸 WebView。
 */
class WebViewPane(
    private val browserSessionId: BrowserSessionId,
    private val initialUrl: String?,
    private val browserSessionBinder: DriverSessionBinder? = null,
    private val inputMode: WebViewPaneInputMode = WebViewPaneInputMode.AGENT,
    private val configureWebView: (WebView) -> Unit = {},
) : DisplayPane {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var host: BrowserShellHost? = null
    private var sessionBinding: AutoCloseable? = null
    private var nativeSurface: BrowserNativeSurface? = null

    internal fun driverTarget(): DriverSessionTarget = checkNotNull(host) { "浏览器页面尚未创建" }.controller

    fun bindNativeSurface(surface: BrowserNativeSurface) {
        check(nativeSurface == null) { "浏览器表面已绑定" }
        nativeSurface = surface
        host?.controller?.bindNativeSurface(surface)
    }
    private var currentUrl: String? = initialUrl
    private var currentState = WebViewPaneState(
        url = initialUrl ?: EMPTY_BROWSER_URL,
        canGoBack = false,
        canGoForward = false,
        loadingState = if (initialUrl == null) {
            WebViewPaneLoadingState.IDLE
        } else {
            WebViewPaneLoadingState.LOADING
        },
    )
    private val stateObservers = CopyOnWriteArraySet<(WebViewPaneState) -> Unit>()
    private val rendererExitObservers = mutableSetOf<() -> Unit>()
    private val stateWatch = object : Runnable {
        override fun run() {
            val browserHost = host ?: return
            if (browserHost.rendererExit != null) return
            publishBrowserState(browserHost)
            mainHandler.postDelayed(this, BROWSER_STATE_WATCH_INTERVAL_MS)
        }
    }

    override fun createView(context: Context): View {
        val existingHost = host
        if (existingHost != null) {
            return existingHost.rootView
        }

        val createdHost = BrowserShellHost(context) {
            currentState = currentState.copy(
                canGoBack = false,
                canGoForward = false,
                loadingState = WebViewPaneLoadingState.DISCONNECTED,
            )
            stateObservers.forEach { it(currentState) }
            rendererExitObservers.toList().forEach { it() }
        }.apply {
            configureWebView(controller.getWebView())
            configure(
                BrowserShellConfig(
                    initialUrl = currentUrl,
                    inputMode = when (inputMode) {
                        WebViewPaneInputMode.AGENT -> BrowserShellInputMode.AGENT
                        WebViewPaneInputMode.COLLABORATION -> BrowserShellInputMode.COLLABORATION
                    },
                ),
            )
        }
        host = createdHost
        nativeSurface?.let(createdHost.controller::bindNativeSurface)
        sessionBinding = browserSessionBinder?.bind(
            browserSessionId,
            createdHost.controller,
        )
        // 虚拟屏会延后创建内容 View；先注册的观察者也必须在真实宿主就绪后开始观察。
        publishBrowserState(createdHost)
        if (stateObservers.isNotEmpty()) mainHandler.post(stateWatch)
        return createdHost.rootView
    }

    internal fun updateSiteIdentity(apply: () -> Unit) {
        val browserHost = host?.takeIf { it.rendererExit == null } ?: return
        val shouldReload = browserHost.controller.getWebView().progress == 100 && currentState.url != EMPTY_BROWSER_URL
        apply()
        // UA 改动会让仍在加载的页面自动重新开始；已完成的页面才需要显式刷新。
        if (shouldReload) browserHost.controller.reload()
    }

    fun loadUrl(url: String) {
        require(url.isNotBlank()) { "url 不能为空" }
        if (url == currentUrl) return
        currentUrl = url
        val browserHost = host?.takeIf { it.rendererExit == null } ?: return
        browserHost.controller.navigateAddressInput(url)
    }

    fun observeBrowserState(observer: (WebViewPaneState) -> Unit): AutoCloseable {
        host?.let(::publishBrowserState)
        stateObservers += observer
        observer(currentState)
        if (stateObservers.size == 1 && host != null) {
            mainHandler.post(stateWatch)
        }
        return AutoCloseable {
            stateObservers -= observer
            if (stateObservers.isEmpty()) {
                mainHandler.removeCallbacks(stateWatch)
            }
        }
    }

    fun executeBrowserCommand(command: WebViewPaneCommand): Boolean {
        val browserHost = host?.takeIf { it.rendererExit == null } ?: return false
        // 收起仅移除窗口，地址栏命令仍应在浏览器主线程执行。
        mainHandler.post {
            if (host !== browserHost || browserHost.rendererExit != null) return@post
            when (command) {
                WebViewPaneCommand.GoBack -> browserHost.controller.goBack()
                WebViewPaneCommand.GoForward -> browserHost.controller.goForward()
                WebViewPaneCommand.Reload -> browserHost.controller.reload()
                WebViewPaneCommand.StopLoading -> browserHost.controller.stopLoading()
                is WebViewPaneCommand.Navigate -> {
                    currentUrl = command.address
                    browserHost.controller.navigateAddressInput(command.address)
                }
            }
            publishBrowserState(browserHost)
        }
        return true
    }

    /** Confirms the browser has processed the new layout before awaiting its output texture. */
    internal fun awaitVisualLayout(size: Size, onReady: () -> Unit): AutoCloseable {
        val browserHost = checkNotNull(host) { "浏览器尚未附着到虚拟屏" }
        val root = browserHost.rootView
        val webView = browserHost.controller.getWebView()
        var observing = true
        fun complete() {
            if (!observing || host !== browserHost) return
            observing = false
            onReady()
        }
        val onRendererExit = {
            // 断开提示由普通 View 绘制，不能再等待 Chromium 提交画面。
            complete()
            root.postInvalidateOnAnimation()
        }
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
            ) {
                if (right - left != size.width || bottom - top != size.height) return
                root.removeOnLayoutChangeListener(this)
                // 父容器量完不代表 Chromium 已经完成重排，让 WebView 确认可绘制状态。
                root.post {
                    if (!observing) return@post
                    if (browserHost.rendererExit != null) {
                        onRendererExit()
                        return@post
                    }
                    rendererExitObservers.add(onRendererExit)
                    webView.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            rendererExitObservers.remove(onRendererExit)
                            if (observing && host === browserHost && browserHost.rendererExit == null) {
                                complete()
                                webView.postInvalidateOnAnimation()
                            }
                        }
                    })
                }
            }
        }
        root.addOnLayoutChangeListener(listener)
        listener.onLayoutChange(root, root.left, root.top, root.right, root.bottom, 0, 0, 0, 0)
        return AutoCloseable {
            observing = false
            rendererExitObservers.remove(onRendererExit)
            root.removeOnLayoutChangeListener(listener)
        }
    }

    /** 虚拟屏输入代理不接收 Chromium 的键盘 ResultReceiver，显式补齐编辑器可见性。 */
    fun revealFocusedEditor(isCurrent: () -> Boolean) {
        val browserHost = host?.takeIf { it.rendererExit == null } ?: return
        val webView = browserHost.controller.getWebView()
        webView.postVisualStateCallback(0, object : android.webkit.WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (host !== browserHost || browserHost.rendererExit != null || !webView.hasFocus() || !isCurrent()) return
                // 只滚动当前编辑器，不改网页样式、viewport meta、焦点、选区或输入内容。
                webView.evaluateJavascript("""
                    (() => {
                        let editor = document.activeElement;
                        while (editor?.shadowRoot?.activeElement) editor = editor.shadowRoot.activeElement;
                        if (!editor || !(editor.matches('input,textarea') || editor.isContentEditable)) return;
                        const viewport = window.visualViewport;
                        if (!viewport) return;
                        const rect = editor.getBoundingClientRect();
                        if (rect.bottom > viewport.offsetTop + viewport.height || rect.top < viewport.offsetTop) {
                            editor.scrollIntoView({block:'nearest', inline:'nearest', behavior:'instant'});
                        }
                    })()
                """.trimIndent(), null)
            }
        })
    }

    @androidx.annotation.MainThread
    internal fun captureFrame(output: DisplayPaneFrameSize): DisplayPaneFrame? =
        host?.let { NativeSurfaceSnapshotter.captureCanvas(it.rootView, output) }

    override fun captureSnapshot(callback: (android.graphics.Bitmap?) -> Unit) {
        val browserHost = host
        if (browserHost == null) {
            callback(null)
            return
        }
        NativeSurfaceSnapshotter.capture(browserHost.rootView, callback)
    }

    override fun dispose() {
        sessionBinding?.close()
        sessionBinding = null
        mainHandler.removeCallbacksAndMessages(null)
        host?.destroy()
        host = null
        stateObservers.clear()
        rendererExitObservers.clear()
    }

    private fun publishBrowserState(browserHost: BrowserShellHost) {
        if (browserHost.rendererExit != null) return
        val webView = browserHost.controller.getWebView()
        val loading = webView.progress in 0 until 100
        val nextState = WebViewPaneState(
            url = browserHost.controller.currentPageUrl()?.takeIf(String::isNotBlank) ?: currentUrl ?: EMPTY_BROWSER_URL,
            canGoBack = webView.canGoBack(),
            canGoForward = webView.canGoForward(),
            loadingState = if (loading) {
                WebViewPaneLoadingState.LOADING
            } else {
                WebViewPaneLoadingState.IDLE
            },
            siteIcon = if (loading) null else webView.favicon,
        )
        if (nextState == currentState) return
        currentState = nextState
        stateObservers.forEach { observer -> observer(nextState) }
    }
}

private const val BROWSER_STATE_WATCH_INTERVAL_MS = 250L
private const val EMPTY_BROWSER_URL = "about:blank"
