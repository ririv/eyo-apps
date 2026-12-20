package com.ririv.infinity.webui

import android.app.Application
import android.content.Context
import com.ririv.infinity.BuildConfig
import com.ririv.infinity.LocalAdbViewModel
import com.ririv.infinity.PhoneScreenPointer
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentViewportViewModel.AndroidDisplayState
import com.ririv.infinity.browserdriver.browserDriverDynamicToolsJson
import com.ririv.infinity.displaytools.AndroidDisplayDynamicToolBridge
import com.ririv.infinity.displaytools.DisplayDynamicToolBridge
import com.ririv.infinity.displaytools.SshRemoteWaylandForwarder
import com.ririv.infinity.displaytools.ViewportSnapshotCapture
import com.ririv.infinity.displaytools.VncDisplayToolBridge
import com.ririv.infinity.displaytools.encodeOwnedViewportBitmap
import com.ririv.infinity.floatingchat.FloatingConversation
import com.ririv.infinity.phonecontrol.AndroidPhoneControlAccess
import com.ririv.infinity.phonecontrol.PhoneControlApproval
import com.ririv.infinity.phonecontrol.PhoneControlHistory
import com.ririv.infinity.phonecontrol.PhoneControlTools
import com.ririv.infinity.phonecontrol.PrimaryScreenDynamicToolBridge
import com.ririv.infinity.phonecontrol.PrimaryScreenPresentation
import com.ririv.infinity.phonecontrol.SecondaryDisplay
import com.ririv.infinity.phonecontrol.PreparedScreenOperation
import com.ririv.infinity.screenguidance.ScreenGuidanceOverlay
import com.ririv.infinity.webui.agenttools.AndroidPlatformTools.Provider
import com.ririv.infinity.webui.agenttools.AndroidPlatformTools.ExecutionScope
import com.ririv.infinity.webui.agenttools.createGodotPreviewTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Android 进程中的唯一 Agent 会话宿主。窗口和网页只是可拆卸的接收方。 */
internal class AppAgentSession(application: Application) {
    val appTheme by lazy { AndroidAppTheme(application) }
    val waylandInput = WaylandInputPreferences(application.getSharedPreferences("wayland", Context.MODE_PRIVATE))
    val viewport = AgentViewportViewModel()
    private val lanDesktopPicker = MutableStateFlow(false)
    val showsLanDesktopPicker = lanDesktopPicker.asStateFlow()

    fun showLanDesktopPicker(show: Boolean) {
        lanDesktopPicker.value = show
    }

    val androidControl = LocalAdbViewModel(application)
    val androidWindowHandoff = AndroidWindowHandoff(application, androidControl, viewport)
    private val window = AppAgentWindowBinding()
    val passiveOverlay = PrimaryScreenPassiveOverlay(application)
    private val conversationPrefs = application.getSharedPreferences("displayed-conversation", Context.MODE_PRIVATE)
    val displayedConversation = DisplayedConversation(
        conversationPrefs.getString("thread-id", null)?.let { FloatingConversation.Thread(it) }
            ?: FloatingConversation.Unselected,
    ) { conversation ->
        // 返回确认前落盘；系统结束进程后重新打开，会话不能退回到上一次选择。
        check(conversationPrefs.edit().putString("thread-id", (conversation as? FloatingConversation.Thread)?.id).commit())
    }
    val phoneControlAccess = AndroidPhoneControlAccess(application, androidControl) { thread ->
        if (!window.isAttached) SecondaryDisplay.WINDOW_REQUIRED
        else when (viewport.androidDisplayState(AgentViewportThreadId(thread))) {
            AndroidDisplayState.CLOSED -> SecondaryDisplay.CLOSED
            AndroidDisplayState.UNBOUND -> SecondaryDisplay.UNBOUND
            AndroidDisplayState.BOUND -> SecondaryDisplay.OPEN
        }
    }
    val phoneControlHistory = PhoneControlHistory(application)
    val phoneControlApproval = PhoneControlApproval { thread ->
        host.notifyConversationInteractionChanged(thread)
    }
    val viewportSnapshots = ViewportSnapshotCapture().apply { setProvider(viewport::capturePaneSnapshot) }
    private val androidViewportSnapshots = ViewportSnapshotCapture().apply {
        setProvider(viewport::captureAndroidPaneSnapshot)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val phoneTools = PhoneControlTools(phoneControlAccess, phoneControlApproval)
    private val remoteWayland = SshRemoteWaylandForwarder(viewport, { host.readyEngine }, application)
    private val waylandTools = DisplayDynamicToolBridge(viewport, remoteWayland::start, remoteWayland::status)
    private val vncSsh = if (BuildConfig.VNC_ENABLED) AppVncSsh(application) { host.readyEngine } else null
    private val vncAutoConnect = vncSsh?.let { AppVncAutoConnect(scope, viewport, it::open) }
    private val vncTools = vncSsh?.let { ssh ->
        VncDisplayToolBridge(
            requestConnection = { threadId, target ->
                window.require("VNC 连接")
                viewport.requestVnc(threadId, target, openTransport = { ssh.open(target) })
            },
            connectionStatus = viewport::vncStatus,
            capture = { threadId ->
                val snapshot = viewport.captureVnc(threadId)
                VncDisplayToolBridge.Frame(snapshot.geometry, encodeOwnedViewportBitmap(snapshot.bitmap))
            },
            sendInput = viewport::sendVncInput,
            closeConnection = viewport::closeVnc,
        )
    }
    private val displayTools = AndroidDisplayDynamicToolBridge(
        viewport, androidControl::requireDisplayBackend, androidViewportSnapshots::capture,
        androidControl::readDisplayUiTree,
    )
    private val godotTool = createGodotPreviewTool(
        context = application,
        prepareDisplay = { threadId ->
            window.require("Godot 预览")
            displayTools.prepareLocalActivity(threadId, "Godot 预览")
        },
        onTaskIcon = viewport::setAndroidTaskIcon,
        callJsonRpc = { host.callFromClient(it) },
    )
    private val floatingLazy = lazy {
        ProcessFloatingAssistant(application, passiveOverlay, host, floatingInteractions, appTheme,
            backgroundMain = { window.require("切到手机主屏").backgroundMain() },
            notifyWeb = window::notifyFloatingAssistant,
            displayedConversation = displayedConversation)
    }
    val floating: ProcessFloatingAssistant by floatingLazy
    val floatingInteractions by lazy { FloatingConversationInteractions(application, host, phoneControlApproval) }

    fun refreshFloatingTheme() {
        if (floatingLazy.isInitialized()) floating.themeChanged()
    }
    private val primaryScreen by lazy {
        PrimaryScreenDynamicToolBridge(androidControl, object : PrimaryScreenPresentation {
            override suspend fun prepareAssistant(threadId: String) = floating.ensureForAutomation()

            override suspend fun <T> withScreenOperation(
                beforeFrames: () -> Unit, afterRestore: () -> Unit,
                prepare: suspend () -> PreparedScreenOperation<T>,
            ): T = floating.windows.withScreenOperation(beforeFrames, afterRestore, prepare,
                requiresClearance = { operation, mayBlock -> operation.requiresClearance(mayBlock) },
                perform = { it.perform() })
        }, PhoneScreenPointer(application, passiveOverlay), ScreenGuidanceOverlay(passiveOverlay)) { thread ->
            displayedConversation.snapshot.conversation == FloatingConversation.Thread(thread)
        }
    }

    val host: AndroidAgentHost = AndroidAgentHost(
        context = application,
        scope = scope,
        executionRuntime = createAppExecutionRuntime(
            application, { permission -> window.require("系统授权").requestPermission(permission) }, viewport,
        ),
        codexHome = application.filesDir.resolve("codex_home"),
        prepareCodexHome = {
            BundledSkillInstaller.install(application, it, godotPreviewAvailable = godotTool != null)
        },
        providers = listOfNotNull(
            Provider({ JSONArray(browserDriverDynamicToolsJson()) }, ExecutionScope.AnyEnvironment) {
                window.require("浏览器工具").executeBrowser(it)
            },
            Provider(waylandTools::dynamicTools, ExecutionScope.AnyEnvironment) {
                window.require("Wayland 副屏")
                waylandTools.execute(it).response
            },
            vncTools?.let { Provider(it::dynamicTools, ExecutionScope.AnyEnvironment, it::execute) },
            Provider(phoneTools::dynamicTools, ExecutionScope.AnyEnvironment, phoneTools::execute),
            Provider(displayTools::dynamicTools, ExecutionScope.Local, phoneControlHistory.recordDisplay {
                window.require("Android 副屏")
                displayTools.execute(it)
            }),
            Provider(PrimaryScreenDynamicToolBridge.Companion::dynamicTools, ExecutionScope.Local, phoneControlHistory.recordPrimary {
                primaryScreen.execute(it)
            }),
            godotTool,
        ),
        observeNativeNotification = { event ->
            phoneControlApproval.observe(event)
            vncAutoConnect?.observeNotification(event)
        },
        observeClientResponse = { request, reply -> vncAutoConnect?.observeResponse(request, reply) },
        androidShell = AndroidShellBridge(androidControl, phoneControlHistory),
        pendingLocalInteractions = { thread ->
            listOfNotNull(phoneControlApproval.read(thread)?.let {
                org.json.JSONObject().put("kind", "phoneControlApproval").put("threadId", thread)
                    .put("requestId", it.getString("requestId")).put("payload", it)
            })
        },
    )

    fun bindWindow(client: AppAgentWindow): AutoCloseable {
        return window.bind(client, onDetached = remoteWayland::close)
    }

    val hasWindow get() = window.isAttached

}
