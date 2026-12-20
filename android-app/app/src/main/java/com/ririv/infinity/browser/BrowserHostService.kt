package com.ririv.infinity.browser

import android.app.Service
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import android.util.Size
import androidx.webkit.ProcessGlobalConfig
import androidx.webkit.WebViewFeature
import com.ririv.infinity.browser.BrowserHostFrameWire.getFrameSize
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.BrowserProcessPages
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.displaypane.WebViewPaneState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.DataOutputStream

/** Receives private browser-session descriptors in the browser process. */
class BrowserHostService : Service() {
    private lateinit var initialization: BrowserHostInitialization
    private lateinit var pages: BrowserProcessPages
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val observers = mutableMapOf<BrowserSessionId, AutoCloseable>()
    private var browserWindow: BrowserPresentedWindow? = null
    private val messenger = Messenger(Handler(Looper.getMainLooper(), ::handleMessage))

    override fun onCreate() {
        super.onCreate()
        initialization = BrowserHostProcess.initialize(this)
        pages = BrowserProcessPages(this) { id ->
            if (browserWindow?.matches(id) == true) closeWindow()
            observers.remove(id)?.close()
        }
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    private fun handleMessage(message: Message): Boolean {
        val data = message.data
        when (message.what) {
            BrowserHostMessage.OPEN -> {
                @Suppress("DEPRECATION")
                val socket = data.getParcelable<ParcelFileDescriptor>(BrowserHostMessage.ENDPOINT)
                val peer = message.replyTo
                val id = data.getString(BrowserHostMessage.SESSION)
                val request = data.getString(BrowserHostMessage.REQUEST)
                if (socket == null || id.isNullOrBlank() || request.isNullOrBlank() || peer == null) {
                    socket?.close()
                    return false
                }
                when (val state = initialization) {
                    BrowserHostInitialization.Ready -> {
                        val size = Size(data.getInt(BrowserHostMessage.WIDTH), data.getInt(BrowserHostMessage.HEIGHT))
                        try {
                            pages.open(BrowserSessionId(id), size, socket)
                        } catch (error: Exception) {
                            reply(peer, BrowserHostMessage.FAILED, id, request, error.message ?: "无法创建浏览器页面")
                            return true
                        }
                        val session = BrowserSessionId(id)
                        if (reply(peer, BrowserHostMessage.OPENED, id, request)) {
                            val page = pages.page(session)
                            val stateObserver = page.observeState { state ->
                                publishState(peer, session, request, state)
                            }
                            val referenceObserver = scope.launch(Dispatchers.Main) {
                                page.windowReference.collect { size ->
                                    reply(peer, BrowserHostMessage.PAGE_WINDOW_REFERENCE, id, request) {
                                        putInt(BrowserHostMessage.WIDTH, size.width)
                                        putInt(BrowserHostMessage.HEIGHT, size.height)
                                    }
                                }
                            }
                            observers[session] = AutoCloseable {
                                referenceObserver.cancel()
                                stateObserver.close()
                            }
                        } else pages.close(session)
                    }
                    is BrowserHostInitialization.Failed -> {
                        socket.close()
                        reply(peer, BrowserHostMessage.FAILED, id, request, state.reason)
                    }
                }
            }
            BrowserHostMessage.CLOSE -> {
                val id = data.getString(BrowserHostMessage.SESSION) ?: return false
                val session = BrowserSessionId(id)
                pages.close(session)
            }
            BrowserHostMessage.PRESENT -> {
                val id = data.getString(BrowserHostMessage.SESSION) ?: return false
                val request = data.getString(BrowserHostMessage.REQUEST) ?: return false
                val peer = message.replyTo ?: return false
                val frame = Rect(data.getInt(BrowserHostMessage.LEFT), data.getInt(BrowserHostMessage.TOP),
                    data.getInt(BrowserHostMessage.RIGHT), data.getInt(BrowserHostMessage.BOTTOM))
                val session = BrowserSessionId(id)
                try {
                    require(!frame.isEmpty) { "浏览器窗口范围无效" }
                    val parent = BrowserWindowParent(checkNotNull(data.getBinder(BrowserHostMessage.PARENT_ACTIVITY)),
                        data.getInt(BrowserHostMessage.DISPLAY_ID))
                    val page = pages.page(session)
                    val existing = browserWindow
                    val host = if (existing != null && !existing.isClosed && existing.parent == parent) existing else {
                        closeWindow()
                        BrowserPresentedWindow(this, parent).also { browserWindow = it }
                    }
                    host.present(BrowserHostWindow.Presentation(session, page, frame,
                        if (data.getBoolean(BrowserHostMessage.INTERACTIVE)) BrowserHostWindow.Interaction.INTERACTIVE
                        else BrowserHostWindow.Interaction.PREVIEW_ONLY,
                        data.getBundle(BrowserHostMessage.TOOLBAR)?.toBrowserAppearance(),
                        data.getBundle(BrowserHostMessage.CHROME)?.decodeBrowserWindowProjection(), request, peer))
                    if (!reply(peer, BrowserHostMessage.WINDOW_READY, id, request)) closeWindow()
                } catch (error: Exception) {
                    Log.e("InfinityBrowser", "无法附着浏览器窗口", error)
                    closeWindow()
                    reply(peer, BrowserHostMessage.WINDOW_FAILED, id, request, error.message ?: "无法显示浏览器窗口")
                }
            }
            BrowserHostMessage.HIDE -> {
                val session = data.getString(BrowserHostMessage.SESSION)?.let(::BrowserSessionId) ?: return false
                val request = data.getString(BrowserHostMessage.REQUEST) ?: return false
                if (browserWindow?.matches(session, request) == true) closeWindow()
            }
            BrowserHostMessage.YIELD_INPUT_TO_CHAT -> {
                val session = data.getString(BrowserHostMessage.SESSION)?.let(::BrowserSessionId) ?: return false
                val request = data.getString(BrowserHostMessage.REQUEST) ?: return false
                browserWindow?.yieldInputToChat(session, request)
            }
            BrowserHostMessage.NAVIGATION -> {
                val id = data.getString(BrowserHostMessage.SESSION)?.let(::BrowserSessionId) ?: return false
                val command = data.getString(BrowserHostMessage.COMMAND)?.let { BrowserHostNavigation.valueOf(it) } ?: return false
                val page = pages.findPage(id) ?: return false
                page.command(command.toPaneCommand(data.getString(BrowserHostMessage.URL)))
            }
            BrowserHostMessage.CAPTURE_FRAME -> {
                @Suppress("DEPRECATION")
                val output = data.getParcelable<ParcelFileDescriptor>(BrowserHostMessage.ENDPOINT) ?: return false
                val session = data.getString(BrowserHostMessage.SESSION)?.let(::BrowserSessionId) ?: run {
                    output.close()
                    return false
                }
                val frame = try {
                    pages.findPage(session)?.captureFrame(data.getFrameSize())
                } catch (error: Exception) {
                    Log.w("InfinityBrowser", "浏览器画面采集失败", error)
                    null
                }
                if (frame == null) output.close() else {
                    scope.launch {
                        try {
                            DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(output)).use { stream ->
                                BrowserHostFrameWire.write(stream, frame)
                            }
                        } catch (error: Exception) {
                            Log.w("InfinityBrowser", "浏览器画面传输失败", error)
                        }
                    }.invokeOnCompletion {
                        try { output.close() }
                        catch (error: java.io.IOException) { Log.w("InfinityBrowser", "关闭浏览器画面流失败", error) }
                        finally { frame.bitmap.recycle() }
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private fun publishState(peer: Messenger, session: BrowserSessionId, request: String, state: WebViewPaneState) {
        val message = Message.obtain(null, BrowserHostMessage.STATE).apply {
            data.putString(BrowserHostMessage.SESSION, session.value)
            data.putString(BrowserHostMessage.REQUEST, request)
            data.putString(BrowserHostMessage.URL, state.url)
            data.putBoolean(BrowserHostMessage.BACK, state.canGoBack)
            data.putBoolean(BrowserHostMessage.FORWARD, state.canGoForward)
            data.putString(BrowserHostMessage.LOADING, state.loadingState.name)
            state.siteIcon?.let { bitmap ->
                val largest = maxOf(bitmap.width, bitmap.height)
                val icon = if (largest <= 96) bitmap else android.graphics.Bitmap.createScaledBitmap(bitmap,
                    (bitmap.width * 96 / largest).coerceAtLeast(1), (bitmap.height * 96 / largest).coerceAtLeast(1), true)
                data.putParcelable(BrowserHostMessage.ICON, icon)
            }
        }
        try { peer.send(message) }
        catch (error: RemoteException) { Log.w("InfinityBrowser", "无法发布浏览器页面状态：${session.value}", error) }
        finally { message.recycle() }
    }

    private fun reply(peer: Messenger, code: Int, id: String, request: String,
        reason: String? = null, fill: android.os.Bundle.() -> Unit = {}): Boolean {
        val message = Message.obtain(null, code).apply {
            data.putString(BrowserHostMessage.SESSION, id)
            data.putString(BrowserHostMessage.REQUEST, request)
            reason?.let { data.putString(BrowserHostMessage.ERROR, it) }
            data.fill()
        }
        return try {
            peer.send(message)
            true
        } catch (error: RemoteException) {
            Log.w("InfinityBrowser", "浏览器客户端已断开：$id", error)
            false
        } finally {
            message.recycle()
        }
    }

    private fun closeWindow() {
        val window = browserWindow
        browserWindow = null
        window?.close()
    }

    override fun onDestroy() {
        try {
            closeWindow()
            observers.values.forEach(AutoCloseable::close)
            observers.clear()
            pages.close()
        } finally {
            scope.cancel()
            super.onDestroy()
        }
    }
}

internal object BrowserHostMessage {
    const val OPEN = 1
    const val CLOSE = 2
    const val OPENED = 3
    const val FAILED = 4
    const val PRESENT = 5
    const val HIDE = 6
    const val WINDOW_READY = 7
    const val WINDOW_FAILED = 9
    const val NAVIGATION = 10
    const val STATE = 11
    const val WINDOW_ACTION = 13
    const val FRAME_READY = 14
    const val CHAT_PARENT_ATTACHED = 15
    const val CHAT_PARENT_DETACHED = 16
    const val YIELD_INPUT_TO_CHAT = 17
    const val CAPTURE_FRAME = 18
    const val PAGE_WINDOW_REFERENCE = 19
    const val PARENT_ACTIVITY = "parentActivity"
    const val DISPLAY_ID = "displayId"
    const val SESSION = "session"
    const val REQUEST = "request"
    const val ENDPOINT = "endpoint"
    const val WIDTH = "width"
    const val HEIGHT = "height"
    const val ERROR = "error"
    const val LEFT = "left"
    const val TOP = "top"
    const val RIGHT = "right"
    const val BOTTOM = "bottom"
    const val INTERACTIVE = "interactive"
    const val COMMAND = "command"
    const val URL = "url"
    const val BACK = "back"
    const val FORWARD = "forward"
    const val LOADING = "loading"
    const val TOOLBAR = "toolbar"
    const val ICON = "icon"
    const val CHROME = "chrome"
    const val ACTION = "action"
    const val PARENT_WINDOW = "parentWindow"
}

internal enum class BrowserHostNavigation {
    BACK, FORWARD, RELOAD, STOP, NAVIGATE;

    fun toPaneCommand(address: String?) = when (this) {
        BACK -> WebViewPaneCommand.GoBack
        FORWARD -> WebViewPaneCommand.GoForward
        RELOAD -> WebViewPaneCommand.Reload
        STOP -> WebViewPaneCommand.StopLoading
        NAVIGATE -> WebViewPaneCommand.Navigate(checkNotNull(address))
    }
}

internal sealed interface BrowserHostInitialization {
    data object Ready : BrowserHostInitialization
    data class Failed(val reason: String) : BrowserHostInitialization
}

private object BrowserHostProcess {
    private var initialized: BrowserHostInitialization? = null

    fun initialize(context: android.content.Context): BrowserHostInitialization {
        initialized?.let { return it }
        // 目录按进程设置一次；Android 8 的可用性由该设备的 WebView 提供方声明。
        val state = try {
            if (WebViewFeature.isStartupFeatureSupported(context, WebViewFeature.STARTUP_FEATURE_SET_DATA_DIRECTORY_SUFFIX)) {
                ProcessGlobalConfig.apply(ProcessGlobalConfig().setDataDirectorySuffix(context, "browser"))
                BrowserHostInitialization.Ready
            } else {
                BrowserHostInitialization.Failed("当前系统 WebView 无法创建独立浏览器数据目录")
            }
        } catch (error: Exception) {
            BrowserHostInitialization.Failed("初始化独立浏览器数据目录失败：${error.message}")
        }
        initialized = state
        return state
    }
}
