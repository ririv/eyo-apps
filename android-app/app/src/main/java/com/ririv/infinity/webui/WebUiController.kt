package com.ririv.infinity.webui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.ririv.infinity.BuildConfig
import com.ririv.infinity.previewcore.WorkspacePreviewRpc
import com.ririv.infinity.displaytools.BrowserDynamicToolBridge
import com.ririv.infinity.floatingchat.NativeFloatingChatHost
import com.ririv.infinity.termux.TermuxCommandPermission
import com.ririv.infinity.termux.TermuxIntegration
import com.ririv.infinity.termux.TermuxIntegrationHost
import com.ririv.infinity.termux.TermuxRuntime
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportHeaderUi
import com.ririv.infinity.agentviewport.AgentWebPresentation
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject

class WebUiController internal constructor(
    context: Context,
    agentSession: AppAgentSession,
    viewportHeader: AgentViewportHeaderUi,
    browserDynamicTools: BrowserDynamicToolBridge,
    backgroundMain: () -> Unit,
    permissionRequester: AppPermissionRequester,
    private val composerAttachments: AndroidComposerAttachments,
) : com.ririv.infinity.webviewhost.WebUiController() {
    companion object {
        private const val TAG = "WebUiController"
    }

    private data class ConversationLink(val hash: String, val onDelivered: () -> Unit)
    private var pendingConversationLink: ConversationLink? = null

    fun openConversationLink(hash: String, onDelivered: () -> Unit) {
        pendingConversationLink = ConversationLink(hash, onDelivered)
        deliverConversationLink()
    }

    private fun deliverConversationLink() {
        val link = pendingConversationLink ?: return
        if (!navigateAttachedDocumentHash(link.hash)) return
        pendingConversationLink = null
        link.onDelivered()
    }

    private val appContext = context.applicationContext
    private val dictionary by lazy { NativeDictionary(appContext) }
    private val textSelectionToolbar = TextSelectionToolbar { selectionId, result ->
        postMessage(JSONObject().put("jsonrpc", "2.0").put("method", "host/textSelectionToolbarFinished")
            .put("params", JSONObject().put("selectionId", selectionId).put("result", result.wireName)).toString())
    }
    private val agentViewportViewModel = agentSession.viewport
    private val viewportHeaderRpc = AgentViewportHeaderRpc(agentViewportViewModel, viewportHeader)
    private val appTheme = agentSession.appTheme
    private val phoneFloating = agentSession.floating
    private val floatingAssistantRpc = FloatingAssistantRpc(phoneFloating)
    private val floatingChat: NativeFloatingChatHost by lazy {
        NativeFloatingChatHost(
            context = appContext,
            chrome = agentViewportViewModel.chrome,
            passiveOverlay = agentSession.passiveOverlay,
            composer = { nativeComposer.CompactContent() },
        ) { event ->
            workspaceInteractions.event(event)
        }
    }
    private val workspaceInteractions: WorkspaceFloatingInteractions by lazy {
        WorkspaceFloatingInteractions(agentSession.floatingInteractions, agentSession.host.conversationEvents, floatingChat,
            appContext.getString(com.ririv.infinity.R.string.floating_assistant_native_error)) { event ->
            postMessage(JSONObject().put("jsonrpc", "2.0").put("method", "host/floatingChatEvent")
                .put("params", event).toString())
        }
    }
    private val nativeComposer: com.ririv.infinity.nativecomposer.NativeComposerHost by lazy {
        com.ririv.infinity.nativecomposer.NativeComposerHost(
            context = appContext,
            onFocusChanged = floatingChat::onComposerFocus,
            onCompactSubmissionAccepted = floatingChat::onComposerSubmissionAccepted,
            onPersistenceFailure = { error ->
                Log.e(TAG, "native composer persistence failed type=${error.javaClass.simpleName}")
                postMessage(JSONObject().put("jsonrpc", "2.0").put("method", "host/nativeEditorFailure")
                    .put("params", JSONObject().put("operation", "save")).toString())
            },
        ) { state ->
            postMessage(JSONObject().put("jsonrpc", "2.0").put("method", "host/nativeEditorChanged")
                .put("params", state).toString())
        }
    }

    fun bindNativeComposerHost(view: android.view.View?) {
        nativeComposer.bindHost(view)
        val parent = view as? com.ririv.infinity.webviewhost.WebUiHostFrame
        viewportHeaderRpc.bind(parent?.webView)
        if (parent == null) workspaceInteractions.unbind()
        floatingChat.bindHost(parent)
    }
    fun updateNativeComposerIme(frame: com.ririv.infinity.webviewhost.HostImeAnimationFrame) {
        nativeComposer.onImeAnimation(frame.bottomPx, frame.safeBottomPx)
        floatingChat.onIme(frame.bottomPx)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val previewRpc = WorkspacePreviewRpc(appContext)
    private val phoneControlRpc = PhoneControlRpc(appContext, agentSession.phoneControlAccess, agentSession.phoneControlHistory)
    private val waylandInputRpc = WaylandInputRpc(agentSession.waylandInput)
    private val openLanDesktopPicker = { agentSession.showLanDesktopPicker(true) }
    private val phoneControlApprovalRpc = PhoneControlApprovalRpc(agentSession.phoneControlApproval)
    // 需要 Activity 判断运行时权限是否还能弹框，并从当前界面打开系统设置页。
    private val permissionGrants = AndroidPermissionGrants(context, permissionRequester::request)
    private val systemPermissionsRpc = SystemPermissionsRpc(context, permissionGrants)
    private val termuxIntegrationRpc = TermuxIntegrationRpc(
        TermuxIntegration(appContext, object : TermuxIntegrationHost {
            override fun commandPermission(): TermuxCommandPermission =
                when (val state = permissionGrants.runtimeState(TermuxRuntime.RUN_COMMAND_PERMISSION)) {
                    PermissionState.Granted -> TermuxCommandPermission.Granted
                    is PermissionState.Missing -> when (state.grant) {
                        PermissionGrant.DIALOG -> if (permissionGrants.wasRequested(TermuxRuntime.RUN_COMMAND_PERMISSION)) {
                            TermuxCommandPermission.Missing.DIALOG
                        } else {
                            TermuxCommandPermission.Missing.FIRST_DIALOG
                        }
                        PermissionGrant.SETTINGS -> TermuxCommandPermission.Missing.SETTINGS
                        PermissionGrant.RESTRICTED -> error("Termux 命令权限不使用受限设置")
                    }
                    PermissionState.Unavailable -> error("Termux 命令权限状态不可用")
                }

            override suspend fun requestCommandPermission() =
                permissionGrants.grantRuntime(TermuxRuntime.RUN_COMMAND_PERMISSION)

            override suspend fun openActivity(intent: Intent): Boolean = permissionGrants.open(intent)
        }),
    )
    private val workspaceRpc = AgentWorkspaceRpc(agentViewportViewModel, ::postMessage, agentSession.viewportSnapshots::capture)
    private val window = AppAgentWindow(
        requestPermission = permissionRequester::request,
        executeBrowser = browserDynamicTools::execute,
        backgroundMain = backgroundMain,
        notifyFloatingAssistant = { postMessage(FloatingAssistantRpc.notification(it)) },
    )
    private val bindWindow = { agentSession.bindWindow(window) }
    private var windowBinding: AutoCloseable? = null
    private val webBridge = AppWebBridge(
        context = appContext,
        authorizationReturnActivity = com.ririv.infinity.MainActivity::class.java,
        scope = scope,
        agentHost = agentSession.host,
        postMessage = { message, observe -> postMessage(message, observe?.let { callback -> { callback(it.name) } }) },
        debug = BuildConfig.DEBUG,
    )

    fun bind() {
        check(windowBinding == null)
        windowBinding = bindWindow()
        webBridge.bind()
    }

    fun setDirectoryPicker(picker: (() -> Unit)?) = webBridge.setDirectoryPicker(picker)

    fun onDirectoryPicked(uri: Uri?) = webBridge.onDirectoryPicked(uri)

    fun close() {
        textSelectionToolbar.clear()
        windowBinding?.close()
        windowBinding = null
        webBridge.close()
        nativeComposer.close()
        workspaceInteractions.close()
        floatingChat.close()
        scope.cancel()
    }

    fun setAgentWebPresentation(presentation: AgentWebPresentation, workspaceThreadIds: Set<AgentViewportThreadId>) {
        workspaceRpc.setPresentation(presentation, workspaceThreadIds)
    }

    fun setWorkspaceWindowToken(token: android.os.IBinder?) {
        floatingChat.setWorkspaceWindowToken(token)
    }

    override fun onAttached() {
        webBridge.onAttached()
        deliverConversationLink()
        workspaceRpc.postPresentation()
        postMessage(JSONObject().put("jsonrpc", "2.0").put("method", "host/nativeEditorAvailable")
            .put("params", JSONObject().put("available", false).put("floatingChat",true)).toString())
        postMessage(JSONObject().put("jsonrpc", "2.0").put("method", "host/textSelectionToolbarAvailable")
            .put("params", JSONObject()).toString())
        phoneFloating.publishPreference()
    }

    override fun onDetached() {
        composerAttachments.abandonPendingSelection()
        textSelectionToolbar.clear()
        webBridge.onDetached()
        nativeComposer.detach()
        workspaceInteractions.unbind()
        floatingChat.reset()
        viewportHeaderRpc.clear()
    }

    override fun onMessage(message: String) {
        webBridge.onMessage(message, ::handleMainThreadRequest, ::handleLocalJsonRpc)
    }

    override fun interceptRequest(uri: Uri, request: WebResourceRequest?): WebResourceResponse? {
        val isThemeBootstrap = if (BuildConfig.BUILD_TYPE == "debugServer") {
            uri.scheme == "http" && uri.host == "localhost" && uri.port == 5173 &&
                uri.path == "/infinity-theme-host.js"
        } else {
            uri.scheme == "https" && uri.host == "appassets.androidplatform.net" && uri.port == -1 &&
                uri.path == "/assets/infinity-theme-host.js"
        }
        if (isThemeBootstrap && request?.method == "GET") {
            return WebResourceResponse(
                "application/javascript", "UTF-8", 200, "OK",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(appTheme.bootstrapScript().toByteArray(Charsets.UTF_8)),
            )
        }
        return webBridge.intercept(uri)
    }

    fun onForeground() = webBridge.onForeground()
    fun onBackground() = webBridge.onBackground()

    private fun handleMainThreadRequest(request: JSONObject): String? {
        val method = request.optString("method")
        if (method == "i-platform/workspace/header") return viewportHeaderRpc.handle(request)
        if (method !in setOf("i-platform/editor", "i-platform/floatingChat", "i-platform/appTheme/update", "i-platform/textSelectionToolbar")) {
            return null
        }
        // 编辑动作在主线程按消息到达顺序处理，不与 IO 协程竞争挂载、替换和关闭。
        val id = request.opt("id")
        return try {
            val params = request.getJSONObject("params")
            if (method == "i-platform/editor" && params.getString("action") == "open") {
                require(params.getJSONObject("presentation").getString("variant") == "compact") { "原生输入栏仅用于副屏与悬浮操作" }
            }
            val result = when (method) {
                "i-platform/editor" -> nativeComposer.handle(params)
                "i-platform/textSelectionToolbar" -> textSelectionToolbar.handle(
                    checkNotNull(attachedWebView()) { "当前 WebView 未连接" },
                    params,
                )
                "i-platform/floatingChat" -> workspaceInteractions.handle(params)
                "i-platform/appTheme/update" -> {
                    if (appTheme.update(params)) phoneFloating.themeChanged()
                    JSONObject()
                }
                else -> error("未注册原生界面请求")
            }
            createResponse(id, result)
        } catch (error: Exception) {
            Log.e(TAG, "native UI request failed method=$method type=${error.javaClass.simpleName}")
            createErrorResponse(id, -32602, error.message ?: "native UI request failed")
        }
    }

    private suspend fun handleLocalJsonRpc(json: JSONObject): String? {
        val method = json.optString("method")
        val params = json.optJSONObject("params")
        val id = json.opt("id")

        val sharedRpc = SharedMobilePlatformRpc.fromWireName(method)
        if (sharedRpc != null) return handleSharedPlatformRpc(sharedRpc, params, id)

        when (method) {
            "i-platform/remoteDesktop/capability" ->
                return createResponse(id, JSONObject().put("enabled", BuildConfig.VNC_ENABLED))
            "i-platform/remoteDesktop/openPicker" -> {
                if (!BuildConfig.VNC_ENABLED) return createErrorResponse(id, -32601, "当前构建未启用 VNC")
                openLanDesktopPicker()
                return createResponse(id)
            }
        }
        phoneControlApprovalRpc.handle(method, params, id)?.let { return it }
        waylandInputRpc.handle(method, params, id)?.let { return it }
        val phoneControlReply = phoneControlRpc.handle(method, params, id)
        if (phoneControlReply != null) return phoneControlReply
        val systemPermissionsReply = systemPermissionsRpc.handle(method, params, id)
        if (systemPermissionsReply != null) return systemPermissionsReply
        val termuxIntegrationReply = termuxIntegrationRpc.handle(method, id)
        if (termuxIntegrationReply != null) return termuxIntegrationReply

        floatingAssistantRpc.handle(method, params, id)?.let { return it }

        webBridge.handlePlatformRequest(method, params, id)?.let { return it }
        val workspaceReply = workspaceRpc.handle(method, params, id)
        if (workspaceReply != null) return workspaceReply

        val rpcResult = previewRpc.maybeHandle(json) ?: return null
        if (rpcResult.fd != -1 || rpcResult.dispatchToRust) {
            return null
        }
        return rpcResult.json
    }

    private suspend fun handleSharedPlatformRpc(method: SharedMobilePlatformRpc, params: JSONObject?, id: Any?): String =
        when (method) {
            SharedMobilePlatformRpc.OpenBrowser -> webBridge.openBrowser(params, id)
            SharedMobilePlatformRpc.OpenAuthorizationUrl -> webBridge.openAuthorizationUrl(params, id)
            SharedMobilePlatformRpc.PickDirectory -> webBridge.pickDirectory(id)
            SharedMobilePlatformRpc.FsList -> createResponse(id, previewRpc.listFiles(params ?: JSONObject()))
            SharedMobilePlatformRpc.PreviewOpen -> createResponse(id, previewRpc.openPreview(params ?: JSONObject()))
            SharedMobilePlatformRpc.PickComposerAttachments -> composerAttachments.rpc(params, id)
            SharedMobilePlatformRpc.DictionaryRequest -> dictionary.request(params, id)
            SharedMobilePlatformRpc.DictionaryChooseLibrary -> webBridge.pickDirectory(id, dictionary::setLibrary)
        }
}
