package com.ririv.infinity.displaypane

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.MainThread
import com.ririv.infinity.browserdriver.BrowserNativeSurface
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.browserdriver.DriverSessionTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Browser process content whose driver and page outlive the presenting window. */
@MainThread
class RetainedBrowserPage(
    context: Context,
    sessionId: BrowserSessionId,
    initialUrl: String?,
    initialSize: Size,
) : AutoCloseable {
    init { require(initialSize.width > 0 && initialSize.height > 0) { "浏览器视口尺寸必须大于零" } }

    private val mobileCanvas = initialSize
    private val desktopCanvas = desktopBrowserCanvas(context.resources.displayMetrics.density)
    private var windowSize = initialSize
    private val _settings = MutableStateFlow(BrowserPageSettings())
    val settings = _settings.asStateFlow()
    val windowReference = settings.map { it.windowReference(desktopCanvas, mobileCanvas) }.distinctUntilChanged()
    private val canvasSize: Size get() = _settings.value.canvas(desktopCanvas, mobileCanvas, windowSize)
    private lateinit var siteIdentity: BrowserSiteIdentity
    private val pane = WebViewPane(sessionId, initialUrl, inputMode = WebViewPaneInputMode.COLLABORATION) { view ->
        siteIdentity = BrowserSiteIdentity(view).also { it.apply(_settings.value.siteMode) }
    }
    private val attachment = BrowserWindowAttachment(context, pane::createView)
    private val windows = BrowserOwnedWindows(ownsContext = attachment::ownsContext)
    private sealed interface Window {
        data object Hidden : Window
        data class Visible(val binding: AutoCloseable) : Window
        data object Closed : Window
    }
    private var window: Window = Window.Hidden

    val driverTarget: DriverSessionTarget
        get() = pane.driverTarget()

    init {
        pane.bindNativeSurface(object : BrowserNativeSurface {
            override val nativeWindows = windows
            override fun captureSnapshot(callback: (Bitmap?) -> Unit) = pane.captureSnapshot(callback)
            override fun dispatchTouchEvent(event: MotionEvent): Boolean = attachment.content.dispatchTouchEvent(event)
        })
        // 窗口还没打开时，工具使用这块独立的页面画布。
        measureDetachedCanvas()
    }

    private fun measureDetachedCanvas() {
        val size = canvasSize
        attachment.content.apply {
            measure(View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size.height, View.MeasureSpec.EXACTLY))
            layout(0, 0, size.width, size.height)
        }
    }

    fun updateWindowSize(size: Size): Size {
        windowSize = size
        return canvasSize
    }

    fun setSettings(settings: BrowserPageSettings) {
        val previous = _settings.value
        if (settings == previous) return
        _settings.value = settings
        if (window == Window.Hidden) measureDetachedCanvas()
        if (settings.siteMode != previous.siteMode) {
            pane.updateSiteIdentity { siteIdentity.apply(settings.siteMode) }
        }
    }

    fun attach(windowHost: Context, slot: ViewGroup): AutoCloseable {
        check(window == Window.Hidden) { "只有收起的浏览器页面可以附着窗口" }
        val visible = Window.Visible(attachment.attach(windowHost, slot))
        window = visible
        return AutoCloseable { if (window === visible) detach(visible) }
    }

    private fun detach(visible: Window.Visible) {
        try {
            windows.dismiss()
        } finally {
            visible.binding.close()
            window = Window.Hidden
        }
    }

    fun observeState(observer: (WebViewPaneState) -> Unit): AutoCloseable = pane.observeBrowserState(observer)
    fun command(command: WebViewPaneCommand): Boolean = pane.executeBrowserCommand(command)
    @androidx.annotation.MainThread
    fun captureFrame(output: DisplayPaneFrameSize): DisplayPaneFrame? = pane.captureFrame(output)

    fun createLiveDisplay(context: Context, pageContext: Context): BrowserLiveDisplay =
        BrowserLiveDisplay(context, pageContext, this)

    internal fun revealFocusedEditor(isCurrent: () -> Boolean) = pane.revealFocusedEditor(isCurrent)

    fun awaitVisualLayout(size: Size, onReady: () -> Unit): AutoCloseable = pane.awaitVisualLayout(size, onReady)

    override fun close() {
        if (window == Window.Closed) return
        window = Window.Closed
        try {
            windows.close()
        } finally {
            attachment.close()
            pane.dispose()
        }
    }
}
