package com.ririv.infinity.browser

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Size
import androidx.annotation.MainThread
import com.ririv.infinity.agentviewport.AgentBrowserToolbarAppearance
import com.ririv.infinity.agentviewport.AgentBrowserWindowAction
import com.ririv.infinity.agentviewport.AgentBrowserWindowProjection
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.browserdriver.DriverSessionTarget
import com.ririv.infinity.displaypane.RemoteBrowserDriverTarget
import com.ririv.infinity.displaypane.DisplayPaneFrame
import com.ririv.infinity.displaypane.DisplayPaneFrameSize
import com.ririv.infinity.browser.BrowserHostFrameWire.putFrameSize
import java.io.DataInputStream
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.displaypane.WebViewPaneLoadingState
import com.ririv.infinity.displaypane.WebViewPaneState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.UUID

/** Owns Android service binding without placing page ownership in the chat Activity. */
@MainThread
internal class BrowserHostClient(context: Context) : AutoCloseable {
    sealed interface PageStatus {
        data object Opened : PageStatus
        data class Failed(val reason: String) : PageStatus
    }

    private data class Request(val token: String, val onStatus: (PageStatus) -> Unit,
        val onReference: (Size) -> Unit, val onState: (WebViewPaneState) -> Unit)
    private sealed interface Page {
        val request: Request
        data class Pending(override val request: Request, val size: Size, val descriptor: ParcelFileDescriptor) : Page
        data class Opening(override val request: Request) : Page
        data class Open(override val request: Request) : Page
    }
    private sealed interface Connection {
        data object Unbound : Connection
        data object Binding : Connection
        data class Connected(val remote: Messenger) : Connection
    }
    private data class WindowRequest(
        val session: BrowserSessionId,
        val token: String,
        val parent: BrowserWindowParent,
        var onFailed: (String) -> Unit,
        var onAction: (AgentBrowserWindowAction) -> Unit,
        var onFrameReady: (Size) -> Unit,
        var projection: AgentBrowserWindowProjection?,
    )
    private sealed interface Window {
        data object Hidden : Window
        data class Preparing(val request: WindowRequest) : Window
        data class Presented(val request: WindowRequest) : Window
    }

    private val application = context.applicationContext
    private val pages = mutableMapOf<BrowserSessionId, Page>()
    private var connection: Connection = Connection.Unbound
    private var window: Window = Window.Hidden
    private val _workspaceWindowToken = MutableStateFlow<IBinder?>(null)
    val workspaceWindowToken = _workspaceWindowToken.asStateFlow()
    private val observer = Messenger(Handler(Looper.getMainLooper(), ::receiveStatus))
    private val binding = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (connection != Connection.Binding) return
            val remote = Messenger(service)
            connection = Connection.Connected(remote)
            pages.toMap().forEach { (id, page) -> if (page is Page.Pending) startPage(remote, id, page) }
        }
        override fun onServiceDisconnected(name: ComponentName) = disconnect("浏览器进程已断开")
        override fun onBindingDied(name: ComponentName) = disconnect("浏览器服务绑定已失效")
        override fun onNullBinding(name: ComponentName) = disconnect("浏览器服务没有提供连接")
    }

    fun driverTarget(session: BrowserSessionId, size: Size, onStatus: (PageStatus) -> Unit,
        onReference: (Size) -> Unit = {},
        onState: (WebViewPaneState) -> Unit): DriverSessionTarget =
        RemoteBrowserDriverTarget { id, descriptor ->
            check(id == session.value) { "浏览器驱动会话与工作区不一致" }
            check(session !in pages) { "浏览器页面已存在：$id" }
            val pending = Page.Pending(Request(UUID.randomUUID().toString(), onStatus, onReference, onState), size,
                ParcelFileDescriptor.dup(descriptor.fileDescriptor))
            pages[session] = pending
            when (val state = connection) {
                Connection.Unbound -> {
                    val accepted = try {
                        application.bindService(Intent(application, BrowserHostService::class.java), binding,
                            Context.BIND_AUTO_CREATE)
                    } catch (error: Exception) {
                        pages.remove(session)
                        try { pending.descriptor.close() } catch (cleanup: Exception) { error.addSuppressed(cleanup) }
                        throw error
                    }
                    if (accepted) connection = Connection.Binding
                    else {
                        pages.remove(session)
                        pending.descriptor.close()
                        error("Android 未能绑定独立浏览器服务")
                    }
                }
                Connection.Binding -> Unit
                is Connection.Connected -> startPage(state.remote, session, pending)
            }
        }

    private fun startPage(remote: Messenger, id: BrowserSessionId, pending: Page.Pending) {
        pages[id] = Page.Opening(pending.request)
        try {
            pending.descriptor.use { descriptor ->
                val message = Message.obtain(null, BrowserHostMessage.OPEN).apply {
                    replyTo = observer
                    data.putString(BrowserHostMessage.SESSION, id.value)
                    data.putString(BrowserHostMessage.REQUEST, pending.request.token)
                    data.putInt(BrowserHostMessage.WIDTH, pending.size.width)
                    data.putInt(BrowserHostMessage.HEIGHT, pending.size.height)
                    data.putParcelable(BrowserHostMessage.ENDPOINT, descriptor)
                }
                try { remote.send(message) } finally { message.recycle() }
            }
        } catch (error: RemoteException) {
            disconnect("无法接通浏览器进程：${error.message}")
        }
    }

    private fun receiveStatus(message: Message): Boolean {
        val id = message.data.getString(BrowserHostMessage.SESSION)?.let(::BrowserSessionId) ?: return false
        if (message.what in setOf(BrowserHostMessage.WINDOW_READY, BrowserHostMessage.WINDOW_FAILED,
                BrowserHostMessage.WINDOW_ACTION, BrowserHostMessage.FRAME_READY,
                BrowserHostMessage.CHAT_PARENT_ATTACHED, BrowserHostMessage.CHAT_PARENT_DETACHED)) {
            return receiveWindowStatus(id, message)
        }
        if (message.what == BrowserHostMessage.PAGE_WINDOW_REFERENCE) {
            val opened = pages[id] as? Page.Open ?: return true
            val data = message.data
            if (data.getString(BrowserHostMessage.REQUEST) == opened.request.token) {
                val size = Size(data.getInt(BrowserHostMessage.WIDTH), data.getInt(BrowserHostMessage.HEIGHT))
                check(size.width > 0 && size.height > 0) { "浏览器画布基准无效" }
                opened.request.onReference(size)
            }
            return true
        }
        if (message.what == BrowserHostMessage.STATE) {
            val opened = pages[id] as? Page.Open ?: return true
            if (message.data.getString(BrowserHostMessage.REQUEST) == opened.request.token) {
                val data = message.data
                @Suppress("DEPRECATION")
                val icon = data.getParcelable<Bitmap>(BrowserHostMessage.ICON)
                opened.request.onState(WebViewPaneState(checkNotNull(data.getString(BrowserHostMessage.URL)),
                    data.getBoolean(BrowserHostMessage.BACK), data.getBoolean(BrowserHostMessage.FORWARD),
                    WebViewPaneLoadingState.valueOf(checkNotNull(data.getString(BrowserHostMessage.LOADING))), icon))
            }
            return true
        }
        val previous = pages[id] as? Page.Opening ?: return true
        if (message.data.getString(BrowserHostMessage.REQUEST) != previous.request.token) return true
        val status = when (message.what) {
            BrowserHostMessage.OPENED -> {
                pages[id] = Page.Open(previous.request)
                PageStatus.Opened
            }
            BrowserHostMessage.FAILED -> {
                pages.remove(id)
                PageStatus.Failed(checkNotNull(message.data.getString(BrowserHostMessage.ERROR)))
            }
            else -> return false
        }
        previous.request.onStatus(status)
        unbindIfIdle()
        return true
    }

    fun command(session: BrowserSessionId, command: WebViewPaneCommand): Boolean {
        val type = when (command) {
            WebViewPaneCommand.GoBack -> BrowserHostNavigation.BACK
            WebViewPaneCommand.GoForward -> BrowserHostNavigation.FORWARD
            WebViewPaneCommand.Reload -> BrowserHostNavigation.RELOAD
            WebViewPaneCommand.StopLoading -> BrowserHostNavigation.STOP
            is WebViewPaneCommand.Navigate -> BrowserHostNavigation.NAVIGATE
        }
        return dispatchPage(session, BrowserHostMessage.NAVIGATION) {
            putString(BrowserHostMessage.COMMAND, type.name)
            if (command is WebViewPaneCommand.Navigate) putString(BrowserHostMessage.URL, command.address)
        }
    }

    suspend fun captureFrame(session: BrowserSessionId, size: DisplayPaneFrameSize): DisplayPaneFrame {
        val (input, output) = ParcelFileDescriptor.createPipe()
        return input.use { source ->
            val sent = output.use { sink ->
                dispatchPage(session, BrowserHostMessage.CAPTURE_FRAME) {
                    putParcelable(BrowserHostMessage.ENDPOINT, sink)
                    putFrameSize(size)
                }
            }
            check(sent) { "浏览器页面未就绪，无法截图" }
            withContext(Dispatchers.IO) {
                ParcelFileDescriptor.AutoCloseInputStream(source).use { stream ->
                    BrowserHostFrameWire.read(DataInputStream(stream), size)
                }
            }
        }
    }

    private fun dispatchPage(session: BrowserSessionId, code: Int, fill: android.os.Bundle.() -> Unit): Boolean {
        val remote = (connection as? Connection.Connected)?.remote ?: return false
        if (pages[session] !is Page.Open) return false
        val message = Message.obtain(null, code).apply {
            data.putString(BrowserHostMessage.SESSION, session.value)
            data.fill()
        }
        return try { remote.send(message); true }
        catch (error: RemoteException) { disconnect("浏览器进程已断开：${error.message}"); false }
        finally { message.recycle() }
    }

    fun close(session: BrowserSessionId) {
        if (windowRequest()?.session == session) hide()
        val page = pages.remove(session) ?: return
        if (page is Page.Pending) page.descriptor.close()
        else {
            val remote = (connection as? Connection.Connected)?.remote
            if (remote != null) {
                val message = Message.obtain(null, BrowserHostMessage.CLOSE).apply {
                    data.putString(BrowserHostMessage.SESSION, session.value)
                }
                try { remote.send(message) }
                catch (error: RemoteException) { disconnect("浏览器进程已断开：${error.message}") }
                finally { message.recycle() }
            }
        }
        unbindIfIdle()
    }

    private fun unbindIfIdle() {
        if (pages.isEmpty() && connection != Connection.Unbound) {
            connection = Connection.Unbound
            application.unbindService(binding)
        }
    }

    private fun disconnect(reason: String) {
        if (connection == Connection.Unbound) return
        val previous = pages.values.toList()
        val previousWindow = windowRequest()
        window = Window.Hidden
        _workspaceWindowToken.value = null
        pages.clear()
        unbindIfIdle()
        previous.forEach { page ->
            if (page is Page.Pending) page.descriptor.close()
            page.request.onStatus(PageStatus.Failed(reason))
        }
        previousWindow?.onFailed?.invoke(reason)
    }

    fun present(activity: Activity, session: BrowserSessionId, bounds: Rect, interactive: Boolean,
        onFailed: (String) -> Unit, toolbar: AgentBrowserToolbarAppearance? = null,
        chrome: AgentBrowserWindowProjection? = null, onAction: (AgentBrowserWindowAction) -> Unit = {},
        onFrameReady: (Size) -> Unit = {}) {
        require(!bounds.isEmpty) { "浏览器窗口范围无效" }
        check(pages[session] is Page.Open) { "浏览器页面未绑定：${session.value}" }
        val decor = activity.window.decorView
        val parent = BrowserWindowParent(checkNotNull(activity.window.attributes.token), checkNotNull(decor.display).displayId)
        val previous = windowRequest()
        val request = if (previous?.session == session && previous.parent == parent)
            previous else WindowRequest(session, UUID.randomUUID().toString(), parent, onFailed,
                onAction, onFrameReady, null)
        if (request !== previous) window = Window.Preparing(request)
        if (request !== previous || chrome?.layout != AgentViewportLayout.FULLSCREEN) {
            _workspaceWindowToken.value = null
        }
        request.onFailed = onFailed
        request.onAction = onAction
        request.onFrameReady = onFrameReady
        if (chrome != null && chrome == request.projection) return
        request.projection = chrome
        dispatchWindow(BrowserHostMessage.PRESENT, request) {
            putBinder(BrowserHostMessage.PARENT_ACTIVITY, parent.activity)
            putInt(BrowserHostMessage.DISPLAY_ID, parent.displayId)
            putInt(BrowserHostMessage.LEFT, bounds.left)
            putInt(BrowserHostMessage.TOP, bounds.top)
            putInt(BrowserHostMessage.RIGHT, bounds.right)
            putInt(BrowserHostMessage.BOTTOM, bounds.bottom)
            putBoolean(BrowserHostMessage.INTERACTIVE, interactive)
            toolbar?.let { putBundle(BrowserHostMessage.TOOLBAR, it.toBrowserProjection()) }
            chrome?.let { putBundle(BrowserHostMessage.CHROME, it.encode()) }
        }
    }

    fun hide() {
        val request = windowRequest() ?: return
        window = Window.Hidden
        _workspaceWindowToken.value = null
        dispatchWindow(BrowserHostMessage.HIDE, request)
    }

    fun yieldInputToChat(session: BrowserSessionId): Boolean {
        val request = windowRequest()?.takeIf { it.session == session && it.projection?.layout == AgentViewportLayout.WINDOWED }
            ?: return false
        return dispatchWindow(BrowserHostMessage.YIELD_INPUT_TO_CHAT, request)
    }

    private fun dispatchWindow(code: Int, request: WindowRequest, fill: android.os.Bundle.() -> Unit = {}): Boolean {
        val remote = (connection as? Connection.Connected)?.remote ?: return false
        val message = Message.obtain(null, code).apply {
            replyTo = observer
            data.putString(BrowserHostMessage.SESSION, request.session.value)
            data.putString(BrowserHostMessage.REQUEST, request.token)
            data.fill()
        }
        return try { remote.send(message); true }
        catch (error: RemoteException) { disconnect("浏览器进程已断开：${error.message}"); false }
        finally { message.recycle() }
    }

    private fun windowRequest() = when (val current = window) {
        Window.Hidden -> null
        is Window.Preparing -> current.request
        is Window.Presented -> current.request
    }

    private fun receiveWindowStatus(id: BrowserSessionId, message: Message): Boolean {
        val request = windowRequest() ?: return true
        if (request.session != id || request.token != message.data.getString(BrowserHostMessage.REQUEST)) return true
        when (message.what) {
            BrowserHostMessage.WINDOW_READY -> if (window is Window.Preparing) {
                window = Window.Presented(request)
            }
            BrowserHostMessage.WINDOW_FAILED -> {
                hide()
                request.onFailed(checkNotNull(message.data.getString(BrowserHostMessage.ERROR)))
            }
            BrowserHostMessage.WINDOW_ACTION -> {
                if (window is Window.Presented) {
                    request.onAction(checkNotNull(message.data.getBundle(BrowserHostMessage.ACTION)).decodeBrowserWindowAction())
                }
            }
            BrowserHostMessage.FRAME_READY -> if (window is Window.Presented) {
                request.onFrameReady(Size(message.data.getInt(BrowserHostMessage.WIDTH), message.data.getInt(BrowserHostMessage.HEIGHT)))
            }
            BrowserHostMessage.CHAT_PARENT_ATTACHED -> {
                if (window is Window.Presented && request.projection?.layout == AgentViewportLayout.FULLSCREEN) {
                    _workspaceWindowToken.value = checkNotNull(message.data.getBinder(BrowserHostMessage.PARENT_WINDOW))
                }
            }
            BrowserHostMessage.CHAT_PARENT_DETACHED -> {
                if (_workspaceWindowToken.value == message.data.getBinder(BrowserHostMessage.PARENT_WINDOW)) {
                    _workspaceWindowToken.value = null
                }
            }
        }
        return true
    }

    override fun close() = disconnect("浏览器宿主已关闭")
}
