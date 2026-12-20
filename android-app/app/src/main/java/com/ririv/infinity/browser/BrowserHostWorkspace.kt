package com.ririv.infinity.browser

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import android.view.View
import android.widget.Toast
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.ririv.infinity.agentviewport.AgentBrowserWindowAction
import com.ririv.infinity.agentviewport.AgentBrowserWindowProjection
import com.ririv.infinity.agentviewport.AgentBrowserWorkspacePage
import com.ririv.infinity.agentviewport.AgentBrowserWorkspacePort
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportPane
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.browserdriver.DriverSessionBinder
import com.ririv.infinity.displaypane.DisplayPaneFrame
import com.ririv.infinity.displaypane.DisplayPaneFrameSize
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.displaypane.WebViewPaneLoadingState
import com.ririv.infinity.displaypane.WebViewPaneState
import com.ririv.infinity.displaypane.desktopBrowserCanvas
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Gives the shared workspace a browser page without ever creating a WebView in the chat process. */
internal class BrowserHostWorkspace(
    private val activity: Activity,
    private val lifecycle: LifecycleOwner,
    private val client: BrowserHostClient,
    private val driver: DriverSessionBinder,
    private val onStartupFailure: (BrowserSessionId, String) -> Unit,
) : AgentBrowserWorkspacePort {
    private enum class Phase { OPENING, OPEN, DISCONNECTED, CLOSED }
    private var current: Page? = null
    val workspaceWindowToken = client.workspaceWindowToken

    fun yieldWindowedToChat(x: Int, y: Int): Boolean =
        current?.yieldWindowedToChat(x, y) == true

    override fun open(thread: AgentViewportThreadId, browser: AgentViewportPane.Browser, size: Size): AgentBrowserWorkspacePage =
        Page(browser.sessionId, size)

    private inner class Page(private val session: BrowserSessionId, size: Size) : AgentBrowserWorkspacePage {
        private var phase = Phase.OPENING
        private var state = WebViewPaneState("about:blank", false, false, WebViewPaneLoadingState.IDLE)
        private val listeners = mutableSetOf<(WebViewPaneState) -> Unit>()
        private var pendingWindow: Pair<AgentBrowserWindowProjection, (AgentBrowserWindowAction) -> Unit>? = null
        private var url: String? = null
        private val presented = MutableStateFlow<Size?>(null)
        override val presentedViewSize = presented.asStateFlow()
        // 新页面默认桌面版；浏览器进程随后按实际网站版本发布同一画布基准。
        private val reference = MutableStateFlow(desktopBrowserCanvas(activity.resources.displayMetrics.density))
        override val windowReference = reference.asStateFlow()
        private val binding = driver.bind(session, client.driverTarget(session, size, ::onStatus,
            onReference = { reference.value = it }, onState = ::publish))

        fun yieldWindowedToChat(x: Int, y: Int): Boolean {
            val window = pendingWindow?.first ?: return false
            return window.layout == AgentViewportLayout.WINDOWED && !window.frame.contains(x, y) &&
                client.yieldInputToChat(session)
        }

        private fun onStatus(status: BrowserHostClient.PageStatus) {
            if (phase == Phase.CLOSED) return
            when (status) {
                BrowserHostClient.PageStatus.Opened -> {
                    phase = Phase.OPEN
                    url?.let { client.command(session, WebViewPaneCommand.Navigate(it)) }
                    pendingWindow?.let { (window, handler) -> present(window, handler) }
                }
                is BrowserHostClient.PageStatus.Failed -> {
                    val starting = phase == Phase.OPENING
                    phase = Phase.DISCONNECTED
                    publish(state.copy(canGoBack = false, canGoForward = false, loadingState = WebViewPaneLoadingState.DISCONNECTED))
                    if (starting) onStartupFailure(session, status.reason)
                    Toast.makeText(activity, status.reason, Toast.LENGTH_LONG).show()
                }
            }
        }

        private fun publish(value: WebViewPaneState) {
            if (phase == Phase.CLOSED) return
            state = value
            listeners.toList().forEach { it(value) }
        }

        override fun observeBrowserState(observer: (WebViewPaneState) -> Unit): AutoCloseable {
            listeners += observer
            observer(state)
            return AutoCloseable { listeners -= observer }
        }

        override fun executeBrowserCommand(command: WebViewPaneCommand): Boolean = phase == Phase.OPEN && client.command(session, command)

        override fun setRequestedUrl(url: String) {
            if (this.url == url) return
            this.url = url
            if (phase == Phase.OPEN) client.command(session, WebViewPaneCommand.Navigate(url))
        }

        override fun present(window: AgentBrowserWindowProjection, onAction: (AgentBrowserWindowAction) -> Unit) {
            if (window.transition != null && pendingWindow?.first?.transition != window.transition) presented.value = null
            pendingWindow = window to onAction
            if (phase != Phase.OPEN) return
            current = this
            client.present(activity, session, window.frame, window.interactive,
                onFailed = { reason -> Toast.makeText(activity, reason, Toast.LENGTH_LONG).show() },
                toolbar = window.toolbar, chrome = window, onAction = onAction,
                onFrameReady = { size -> if (current === this) presented.value = size })
        }

        override fun hideWindow() {
            pendingWindow = null
            if (current === this) {
                clearPresentation()
                client.hide()
            }
        }

        private fun clearPresentation() {
            pendingWindow = null
            current = null
            presented.value = null
        }

        override fun createView(context: Context): View = View(context)

        override fun capturePreview(limit: Size, callback: (DisplayPaneFrame?) -> Unit) =
            requestFrame(DisplayPaneFrameSize.FitWithin(limit), callback)

        override fun captureSnapshot(callback: (Bitmap?) -> Unit) =
            requestFrame(DisplayPaneFrameSize.Original) { callback(it?.bitmap) }

        private fun requestFrame(size: DisplayPaneFrameSize, callback: (DisplayPaneFrame?) -> Unit) {
            if (phase != Phase.OPEN) { callback(null); return }
            lifecycle.lifecycleScope.launch {
                val frame = try { client.captureFrame(session, size) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    android.util.Log.w("InfinityBrowser", "读取独立浏览器画面失败", error)
                    callback(null)
                    return@launch
                }
                if (phase != Phase.OPEN) { frame.bitmap.recycle(); callback(null); return@launch }
                callback(frame)
            }
        }

        override fun dispose() {
            if (phase == Phase.CLOSED) return
            phase = Phase.CLOSED
            hideWindow()
            client.close(session)
            binding.close()
            listeners.clear()
            presented.value = null
        }
    }
}
