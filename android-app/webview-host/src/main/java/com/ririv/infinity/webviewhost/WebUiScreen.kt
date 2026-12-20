package com.ririv.infinity.webviewhost

import android.graphics.Color
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebSettings
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.RenderProcessGoneDetail
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.ColorInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 通用的 Web UI 宿主容器。
 * 已集成 FrameLayout 包装层和 Alpha 渐现优化，以防止 WebView 在 Compose 中闪烁。
 */
@Composable
fun WebUiScreen(
    controller: WebUiController,
    modifier: Modifier = Modifier,
    url: String? = null,
    debugEnabled: Boolean = false,
    webConsoleLogEnabled: Boolean = false,
    transparentBackground: Boolean = false,
    presentation: WebUiPresentation = WebUiPresentation.FOREGROUND,
    @ColorInt opaqueBackgroundColor: Int,
    /**
     * 这块 Web UI 如何接管系统返回键。
     *
     * 当外层已经用自己的浮层盖住 Web UI 时应传 [WebUiBackNavigation.Disabled]，把返回键
     * 让给外层，否则 Compose 的返回回调「后注册者优先」会让这里抢走事件。
     */
    backNavigation: WebUiBackNavigation = WebUiBackNavigation.History,
    onHostViewChanged: (View?) -> Unit = {},
    imeHandling: WebUiImeHandling = WebUiImeHandling.Platform,
) {
    val tag = "WebUiScreen"
    val webUiUrl = remember(url) {
        url ?: "https://appassets.androidplatform.net/assets/index.html"
    }
    val usesBundledAssets = remember(webUiUrl) {
        webUiUrl.startsWith("https://appassets.androidplatform.net/assets/")
    }
    val webUiOrigin = remember(webUiUrl) { resolveWebUiOrigin(webUiUrl) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val currentOnHostViewChanged = rememberUpdatedState(onHostViewChanged)
    val hostContainerRef = remember { mutableStateOf<WebUiHostFrame?>(null) }
    val documentSaver = remember(webUiUrl) {
        listSaver<WebUiDocument, String>(
            save = { value ->
                val snapshot = hostContainerRef.value?.liveWebView?.url
                    ?.let { value.navigated(webUiUrl, it) } ?: value
                snapshot.save()
            },
            restore = { saved ->
                restoreWebUiDocument(webUiUrl, saved)
            },
        )
    }
    var document by rememberSaveable(webUiUrl, stateSaver = documentSaver) {
        mutableStateOf<WebUiDocument>(WebUiDocument.Active(webUiUrl))
    }

    val assetLoader = remember(context) {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }

    DisposableEffect(controller) {
        onDispose {
            currentOnHostViewChanged.value(null)
            controller.detach()
        }
    }

    // 持有宿主容器，供返回键回调在按下的瞬间取到 WebView。
    DisposableEffect(Unit) {
        onDispose { hostContainerRef.value = null }
    }

    // 系统返回键：先交给 Web 按 [backNavigation] 处理，处理不了再原样交还系统（通常是退出应用）。
    //
    // 这里刻意不缓存「能否返回」，而是在按下的瞬间实时查询。WebView 对 SPA 的
    // 同文档导航（hash、pushState）何时回调 doUpdateVisitedHistory 并无文档保证，
    // 缓存一旦滞后成 false，用户在浮层打开时按返回就会直接退出应用——那是最糟糕的
    // 失败方式。始终注册、按下时再判断，可以完全绕开这个时序问题。
    //
    // 系统动画的预测式返回开关不影响这里：OnBackPressedCallback 无论该开关如何都会被调用。
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(backDispatcher, backNavigation) {
        if (backDispatcher == null || backNavigation == WebUiBackNavigation.Disabled) {
            onDispose {}
        } else {
            val callback = object : OnBackPressedCallback(true) {
                var disposed = false

                /** 自己消费不了，先摘掉本回调再重新派发，让更外层或系统接手。 */
                fun passToSystem() {
                    if (disposed) return
                    isEnabled = false
                    backDispatcher.onBackPressed()
                    isEnabled = !disposed
                }

                override fun handleOnBackPressed() {
                    val webView = hostContainerRef.value?.liveWebView
                    if (webView == null) {
                        passToSystem()
                        return
                    }
                    when (val navigation = backNavigation) {
                        WebUiBackNavigation.Disabled -> passToSystem()
                        WebUiBackNavigation.History -> {
                            if (webView.canGoBack()) webView.goBack() else passToSystem()
                        }
                        is WebUiBackNavigation.Script -> {
                            webView.evaluateJavascript(navigation.script) { result ->
                                if (hostContainerRef.value?.liveWebView !== webView) return@evaluateJavascript
                                if (result != "true") passToSystem()
                            }
                        }
                    }
                }
            }
            backDispatcher.addCallback(callback)
            onDispose {
                callback.disposed = true
                callback.remove()
            }
        }
    }

    val unavailable = document as? WebUiDocument.Unavailable
    if (unavailable != null) {
        // 渲染进程退出后旧 WebView 不可复用。显式恢复，不静默无限重载或重放业务操作。
        if (presentation == WebUiPresentation.FOREGROUND) Surface(modifier = modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color(opaqueBackgroundColor)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.web_ui_renderer_unavailable))
                    Button(onClick = { document = unavailable.recover() }) {
                        Text(stringResource(R.string.web_ui_restore_page))
                    }
                }
            }
        }
        return
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            // 修复闪烁的核心：使用 FrameLayout 作为稳定的容器
            val container = WebUiHostFrame(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val replayImeInsets = when (imeHandling) {
                WebUiImeHandling.Platform -> null
                is WebUiImeHandling.Host -> installImeAnimationDispatcher(container, imeHandling.onFrame)
            }

            WebView.setWebContentsDebuggingEnabled(debugEnabled)
            val webView = WebView(ctx).apply {
                if (imeHandling is WebUiImeHandling.Host) useHostImeGeometry()
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                
                // 初始透明，防止白屏闪烁
                alpha = 0f
                
                settings.javaScriptEnabled = true
                container.textInput.install(this, webUiUrl, webUiOrigin)
                settings.domStorageEnabled = true
                settings.textZoom = (ctx.resources.configuration.fontScale * 100).roundToInt()
                settings.allowFileAccess = true
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                if (usesBundledAssets) {
                    // 资产入口页 URL 固定，禁用缓存才能确保每次安装后读取到最新 index.html。
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    clearCache(true)
                }

                if (webConsoleLogEnabled) {
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                            val message = buildString {
                                append("[web] ")
                                append(consoleMessage.message())
                                append(" @")
                                append(consoleMessage.sourceId())
                                append(":")
                                append(consoleMessage.lineNumber())
                            }
                            when (consoleMessage.messageLevel()) {
                                ConsoleMessage.MessageLevel.ERROR -> Log.e(tag, message)
                                ConsoleMessage.MessageLevel.WARNING -> Log.w(tag, message)
                                ConsoleMessage.MessageLevel.TIP,
                                ConsoleMessage.MessageLevel.LOG -> Log.d(tag, message)
                                ConsoleMessage.MessageLevel.DEBUG -> Log.v(tag, message)
                            }
                            return true
                        }
                    }
                }
                
                webViewClient = object : WebViewClient() {
                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        if (hostContainerRef.value?.liveWebView === view && url != null) {
                            document = document.navigated(webUiUrl, url)
                        }
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (container.liveWebView !== view) return true
                        val reason = if (detail.didCrash()) RendererExit.CRASHED else RendererExit.TERMINATED
                        Log.e(tag, "renderer exited reason=$reason")
                        // 从此刻起不得读取旧 WebView.url 或在旧 View 上执行命令。
                        document = document.rendererExited(reason)
                        hostContainerRef.value = null
                        currentOnHostViewChanged.value(null)
                        controller.detach()
                        container.releaseWebView()
                        return true
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        container.textInput.dismiss()
                        Log.d(tag, "onPageStarted url=$url")
                        controller.detach()
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val requestUrl = request?.url
                        if (requestUrl != null) {
                            controller.interceptRequest(requestUrl, request)?.let { return it }
                            assetLoader.shouldInterceptRequest(requestUrl)?.let { return it }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        super.onPageFinished(view, url)
                        if (container.liveWebView !== view) return
                        document = document.navigated(webUiUrl, url)
                        notifyConfiguration(view, ctx.resources.configuration)
                        Log.d(tag, "onPageFinished url=$url origin=$webUiOrigin")
                        // 仅在尚未显示时执行淡入动画，避免 SPA 内部跳转重复触发
                        if (view.alpha < 1f) {
                            view.animate().alpha(1f).setDuration(200).start()
                        }
                        if (resolveWebUiOrigin(url) == webUiOrigin) {
                            controller.attach(view, webUiOrigin)
                            replayImeInsets?.invoke()
                        } else {
                            Log.d(tag, "skip attach for foreign origin url=$url")
                        }
                    }
                }
                loadUrl(document.pageUrl)
            }
            
            container.webView = webView
            container.addView(webView)
            applyBackground(container, transparentBackground, opaqueBackgroundColor)
            hostContainerRef.value = container
            container.configurationChanged = { configuration ->
                container.liveWebView?.let { view ->
                    view.settings.textZoom = (configuration.fontScale * 100).roundToInt()
                    notifyConfiguration(view, configuration)
                }
            }
            currentOnHostViewChanged.value(container)
            container.visibility = if (presentation == WebUiPresentation.FOREGROUND) android.view.View.VISIBLE else android.view.View.INVISIBLE
            container
        },
        onRelease = { container ->
            container.liveWebView?.url?.let { document = document.navigated(webUiUrl, it) }
            if (hostContainerRef.value === container) {
                hostContainerRef.value = null
                currentOnHostViewChanged.value(null)
                controller.detach()
            }
            container.releaseWebView()
        },
        update = { container ->
            if (presentation == WebUiPresentation.BACKGROUND) container.textInput.dismiss()
            container.visibility = if (presentation == WebUiPresentation.FOREGROUND) android.view.View.VISIBLE else android.view.View.INVISIBLE
            applyBackground(container, transparentBackground, opaqueBackgroundColor)
            val webView = container.liveWebView ?: return@AndroidView
            if (!pointsToSameDocument(webView.url, webUiUrl)) {
                if (usesBundledAssets) {
                    webView.clearCache(true)
                }
                webView.loadUrl(webUiUrl)
            }
        }
    )
}

/** 后台会话保留同一个 WebView 与消息端口，但不绘制、不接收副屏触摸。 */
enum class WebUiPresentation { FOREGROUND, BACKGROUND }

/** 宿主只通知系统配置，不触发导航或重载。 */
private fun notifyConfiguration(view: WebView, configuration: android.content.res.Configuration) {
    val systemDark = configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    val detail = JSONObject().put("languageTags", configuration.locales.toLanguageTags())
        .put("systemScheme", if (systemDark) "dark" else "light")
    view.evaluateJavascript(
        "window.dispatchEvent(new CustomEvent('infinity:system-configuration', { detail: $detail }));",
        null,
    )
}

private fun applyBackground(
    container: FrameLayout,
    transparent: Boolean,
    @ColorInt opaqueBackgroundColor: Int,
) {
    val color = if (transparent) Color.TRANSPARENT else opaqueBackgroundColor
    container.setBackgroundColor(color)
    (container as WebUiHostFrame).webView.setBackgroundColor(color)
}

private fun resolveWebUiOrigin(url: String): String {
    return if (url.startsWith("https://appassets.androidplatform.net")) {
        "https://appassets.androidplatform.net"
    } else {
        val uri = url.toUri()
        val scheme = uri.scheme
        val host = uri.host
        val port = uri.port
        if (scheme != null && host != null) {
            buildString {
                append(scheme)
                append("://")
                append(host)
                if (port != -1) {
                    append(":")
                    append(port)
                }
            }
        } else {
            url
        }
    }
}
