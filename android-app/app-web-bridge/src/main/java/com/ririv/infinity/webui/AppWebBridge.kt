package com.ririv.infinity.webui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.ririv.infinity.webui.authorization.AuthorizationBrowserController
import com.ririv.infinity.webui.directory.DirectoryPickerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Connects the current Web document to the Android platform and embedded app-server. */
class AppWebBridge(
    context: Context,
    authorizationReturnActivity: Class<out Activity>,
    private val scope: CoroutineScope,
    private val agentHost: AndroidAgentHost,
    private val postMessage: (String, ((String) -> Unit)?) -> Unit,
    debug: Boolean,
) {
    private companion object {
        const val TAG = "WebUiController"
    }

    private val appContext = context.applicationContext
    private val traceHost = System.identityHashCode(this)
    private val trace = BridgeTrace(debug)
    private val authorizationBrowser = AuthorizationBrowserController(appContext, authorizationReturnActivity)
    private val directoryPicker = DirectoryPickerController(appContext) { postMessage(it, null) }
    private val localFileAccess = LocalFileAccess(appContext)
    private val pendingServerRequests = PendingServerRequests()
    private var eventClient: AutoCloseable? = null
    private var startupObserver: Job? = null

    @Volatile
    private var pageAttached = false

    fun bind() {
        check(eventClient == null)
        eventClient = agentHost.bindEventClient(::forwardRustEvent)
        startupObserver = scope.launch {
            launch { agentHost.startupReadiness.collect { traceLifecycle("subscription_ready") } }
            agentHost.startupFailures.collect { publishEngineStartupFailure() }
        }
    }

    fun close() {
        onDetached()
        eventClient?.close()
        eventClient = null
        startupObserver?.cancel()
        startupObserver = null
    }

    fun traceLifecycle(stage: String) = trace.lifecycle(traceHost, stage)

    private fun publishEngineStartupFailure() {
        postMessage(JSONObject().put("jsonrpc", "2.0")
            .put("method", "host/appServerStartupFailed")
            .put("params", JSONObject())
            .toString(), null)
    }

    fun setDirectoryPicker(picker: (() -> Unit)?) {
        val wasAvailable = directoryPicker.isAvailable
        directoryPicker.setPicker(picker)
        if (pageAttached && wasAvailable != directoryPicker.isAvailable) publishDirectoryPickerAvailability()
    }

    private fun publishDirectoryPickerAvailability() {
        postMessage(JSONObject().put("jsonrpc", "2.0")
            .put("method", "host/systemDirectoryPickerAvailability")
            .put("params", JSONObject().put("available", directoryPicker.isAvailable))
            .toString(), null)
    }

    fun onDirectoryPicked(uri: Uri?) = directoryPicker.onPicked(uri)

    fun intercept(uri: Uri) = localFileAccess.intercept(uri)

    fun onAttached() {
        traceLifecycle("page_attached")
        pageAttached = true
        publishDirectoryPickerAvailability()
        // WebView ready 后再初始化，避免首帧渲染被阻塞。
        agentHost.start()
        // 端口可能是在启动失败后才重新附着，当前状态必须重新告知页面。
        if (agentHost.startupFailed) publishEngineStartupFailure()
    }

    fun onDetached() {
        if (pageAttached) traceLifecycle("page_detached")
        pageAttached = false
        abandonPendingServerRequests()
    }

    fun onMessage(
        message: String,
        handleMainThread: (JSONObject) -> String?,
        handleLocal: suspend (JSONObject) -> String?,
    ) {
        val request = runCatching { JSONObject(message) }.getOrNull()
        if (agentHost.isHostOnlyMethod(request?.optString("method"))) {
            postMessage(createErrorResponse(checkNotNull(request).opt("id"), -32601, "此接口只供原生宿主使用"), null)
            return
        }
        request?.let(pendingServerRequests::onPageMessage)
        request?.let(handleMainThread)?.let {
            postMessage(it, null)
            return
        }
        scope.launch {
            logIncomingJsonRpc(message)
            val replyJson = try {
                request?.let { handleLocal(it) } ?: run {
                    Log.d(TAG, "dispatching jsonrpc request to rust")
                    val rustReply = agentHost.callFromClient(message)
                    logRustReply(rustReply)
                    authorizationBrowser.onJsonRpcRequest(message)
                    rustReply
                }
            } catch (error: AgentHostUnavailable) {
                // 只答复请求，不给通知或页面返回的响应再发一个响应。
                val id = request?.takeIf { it.has("method") }?.opt("id")
                createErrorResponse(id, -32000, "Embedded app-server failed to start")
            }
            if (replyJson.isNotBlank()) {
                postMessage(replyJson, null)
            }
        }
    }

    fun onBackground() {
        // 与会话通知共用一个端口，延迟消费时仍按顺序关闭正文动画。
        if (pageAttached) postEngineEvent("host/appServerBackgrounded")
    }

    fun onForeground() {
        trace.lifecycle(traceHost, if (pageAttached) "foreground_attached" else "foreground_detached")
        // 页面未初始化时由 Web 启动流程核对；保留的页面只读取权威状态，不重订阅。
        if (pageAttached) {
            postEngineEvent("host/appServerResumed")
        }
    }

    private fun postEngineEvent(method: String) {
        val eventTrace = trace.begin(method, "host", traceHost)
        postEngineEvent(
            JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", JSONObject()).toString(),
            eventTrace,
        )
    }

    private fun postEngineEvent(payload: String, eventTrace: Long?) {
        postMessage(payload, eventTrace?.let { seq -> { result -> trace.posted(seq, result) } })
    }

    private fun forwardRustEvent(eventJson: String, event: JSONObject?) {
        val eventTrace = run {
            if (event == null) trace.lifecycle(traceHost, "invalid_native_event")
            trace.begin(event?.optString("method").orEmpty(), "native_callback", traceHost)
        }
        authorizationBrowser.onJsonRpcEvent(eventJson)
        if (event != null) {
            pendingServerRequests.onEngineMessage(event)
            // 页面重新加载期间发出的请求会被丢弃，立即代答，不让轮次等待一个不存在的页面。
            if (!pageAttached) abandonPendingServerRequests()
        }
        postEngineEvent(eventJson, eventTrace)
    }

    private fun abandonPendingServerRequests() {
        val replies = pendingServerRequests.abandon()
        if (replies.isEmpty()) return
        Log.w(TAG, "page detached with ${replies.size} unanswered server requests")
        agentHost.rejectUnattendedRequests(replies)
    }

    fun handlePlatformRequest(method: String, params: JSONObject?, id: Any?): String? {
        when (method) {
            "i-platform/appServer/retryStartup" -> {
                if (!agentHost.retry()) {
                    return createErrorResponse(id, -32000, "Embedded app-server is not waiting for a startup retry")
                }
                // Web 页面保留词云；进程订阅登记属于引擎启动尝试。
                traceLifecycle("startup_retry")
                return createResponse(id)
            }
            "i-platform/localFileUrl" -> {
                val path = params?.optString("path")
                if (path.isNullOrBlank()) {
                    return createErrorResponse(id, -32602, "missing path")
                }
                return try {
                    Log.d(TAG, "handling platform rpc method=i-platform/localFileUrl pathLength=${path.length}")
                    createResponse(id, JSONObject().put("url", localFileAccess.createUrl(path)))
                } catch (e: IllegalArgumentException) {
                    Log.e(TAG, "rejected local file url request type=${e.javaClass.simpleName}")
                    createErrorResponse(id, -32602, e.message ?: "invalid local file path")
                } catch (e: Exception) {
                    Log.e(TAG, "failed to create local file url type=${e.javaClass.simpleName}")
                    createErrorResponse(id, -32000, "failed to create local file url")
                }
            }
        }
        return null
    }

    fun openBrowser(params: JSONObject?, id: Any?): String =
        openPlatformUrl(params, id, "external", ::openExternalUrl)

    fun openAuthorizationUrl(params: JSONObject?, id: Any?): String =
        openPlatformUrl(params, id, "authorization", authorizationBrowser::open)

    fun pickDirectory(id: Any?): String = directoryPicker.launch(id)

    fun pickDirectory(id: Any?, resolve: (Uri?) -> JSONObject): String =
        directoryPicker.launchSelection(id, resolve)

    private fun openPlatformUrl(params: JSONObject?, id: Any?, kind: String, open: (String) -> Unit): String {
        val url = requiredStringParam(params, "url") ?: return createErrorResponse(id, -32602, "missing url")
        return try {
            open(url)
            createResponse(id)
        } catch (e: Exception) {
            Log.e(TAG, "failed to open $kind url ${summarizeUrl(url)} type=${e.javaClass.simpleName}")
            createErrorResponse(id, -32000, "failed to open $kind url")
        }
    }

    private fun openExternalUrl(url: String) {
        Log.d(TAG, "opening external url ${summarizeUrl(url)}")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    private fun logIncomingJsonRpc(message: String) {
        val json = try {
            JSONObject(message)
        } catch (_: Exception) {
            Log.d(TAG, "message from web is not json length=${message.length}")
            return
        }
        val method = json.optString("method", "<missing>")
        val id = json.opt("id")
        Log.d(TAG, "message from web method=$method id=$id length=${message.length}")
    }

    private fun logRustReply(message: String) {
        val json = try {
            JSONObject(message)
        } catch (_: Exception) {
            Log.d(TAG, "rust reply is not json length=${message.length}")
            return
        }
        val id = json.opt("id")
        Log.d(TAG, "rust reply id=$id hasError=${json.has("error")} length=${message.length}")
    }

    private fun summarizeUrl(url: String): String {
        val uri = try {
            url.toUri()
        } catch (_: Exception) {
            return "url=<invalid> length=${url.length}"
        }
        return "scheme=${uri.scheme} host=${uri.host} length=${url.length}"
    }
}
