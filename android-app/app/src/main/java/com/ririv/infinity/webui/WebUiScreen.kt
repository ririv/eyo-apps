package com.ririv.infinity.webui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import android.view.View
import com.ririv.infinity.BuildConfig
import com.ririv.infinity.agentviewport.AgentViewportMainScreen
import com.ririv.infinity.agentviewport.AgentViewportHeaderUi
import com.ririv.infinity.agentviewport.AgentWebPresentation
import com.ririv.infinity.agentviewport.webPresentation
import com.ririv.infinity.ui.theme.AppThemeTokens
import com.ririv.infinity.webviewhost.HostImeAnimationFrame
import com.ririv.infinity.webviewhost.HostImeWebDelivery
import com.ririv.infinity.webviewhost.WebUiBackNavigation
import com.ririv.infinity.webviewhost.WebUiImeHandling
import com.ririv.infinity.webviewhost.WebUiPresentation
import com.ririv.infinity.webviewhost.WebUiScreen
import com.ririv.infinity.displaytools.BrowserDynamicToolBridge
import org.json.JSONObject

@Composable
internal fun WebUiScreen(
    agentSession: AppAgentSession,
    viewportHeader: AgentViewportHeaderUi,
    browserDynamicTools: BrowserDynamicToolBridge,
    backgroundMain: () -> Unit,
    modifier: Modifier = Modifier,
    mainScreen: AgentViewportMainScreen = AgentViewportMainScreen.FOREGROUND,
    workspaceWindowToken: android.os.IBinder? = null,
    onHostViewChanged: (View?) -> Unit = {},
    conversationLink: String? = null,
    onConversationLinkDelivered: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val agentViewportViewModel = agentSession.viewport
    val opaqueBackgroundColor = AppThemeTokens.colors.webBackground.toArgb()
    val permissionRequester = remember { AppPermissionRequester() }
    val composerAttachments = rememberAndroidComposerAttachments()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
        permissionRequester::complete,
    )
    val controller = remember {
        WebUiController(
            context = context,
            agentSession = agentSession,
            viewportHeader = viewportHeader,
            browserDynamicTools = browserDynamicTools,
            backgroundMain = backgroundMain,
            permissionRequester = permissionRequester,
            composerAttachments = composerAttachments,
        )
    }
    // 主 WebView 在后台仍被保留；回前台不重新加载，只请页面核对会话状态。
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.onBackground() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onForeground() }
    val onLinkDelivered by rememberUpdatedState(onConversationLinkDelivered)
    LaunchedEffect(controller, conversationLink) {
        if (conversationLink != null) {
            controller.openConversationLink(conversationLink) { onLinkDelivered(conversationLink) }
        }
    }
    val viewportState by agentViewportViewModel.state.collectAsState()
    val androidResize = mainScreen == AgentViewportMainScreen.ANDROID_RESIZE
    val presentation = when (val target = viewportState.webPresentation) {
        // 全屏收起前先在浏览器窗口背后恢复聊天和标题栏，以取得真实的气泡位置。
        // 放大过程中聊天也仍在移动窗口后方，全屏覆盖由宿主在动画结束后公布。
        is AgentWebPresentation.Workspace -> if (mainScreen == AgentViewportMainScreen.BACKGROUND) target
        else AgentWebPresentation.Windowed(target.threadId, target.panel, target.surface)
        else -> target
    }
    LaunchedEffect(controller, androidResize, presentation, viewportState.workspaces.keys) {
        // 缩放期间保留聊天页面和呈现状态，落定后才公布新布局。
        if (!androidResize) controller.setAgentWebPresentation(presentation, viewportState.workspaces.keys)
    }
    LaunchedEffect(controller, workspaceWindowToken) {
        controller.setWorkspaceWindowToken(workspaceWindowToken)
    }
    val directoryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        controller.onDirectoryPicked(uri)
    }
    DisposableEffect(controller, directoryPicker, permissionLauncher) {
        permissionRequester.attach(permissionLauncher::launch)
        controller.bind()
        controller.setDirectoryPicker {
            directoryPicker.launch(null)
        }
        onDispose {
            controller.setDirectoryPicker(null)
            controller.close()
            permissionRequester.detach()
            browserDynamicTools.closeAll()
        }
    }
    val webUiUrl = if (BuildConfig.BUILD_TYPE == "debugServer") {
        "http://localhost:5173/"
    } else {
        null
    }

    val currentMainScreen by rememberUpdatedState(mainScreen)
    val ime = remember { MainChatImeFrame() }
    fun postMainImeAnimation(frame: HostImeAnimationFrame) {
        val density = context.resources.displayMetrics.density
        // 小窗持有编辑焦点时，主聊天不需要随它的键盘缩小。
        val mainOwnsIme = currentMainScreen != AgentViewportMainScreen.FOREGROUND_WITH_PANE_FOCUS
        val bottomCssPx = (if (mainOwnsIme) frame.bottomPx else frame.safeBottomPx) / density
        val safeBottomCssPx = frame.safeBottomPx / density
        val params = JSONObject()
            .put("viewportHeight", frame.viewportHeightPx / density)
            .put("bottom", bottomCssPx)
            .put("safeBottom", safeBottomCssPx)
            .put("gestureLeft", frame.gestureLeftPx / density)
            .put("progress", frame.progress.coerceIn(0f, 1f).toDouble())
            .put("running", mainOwnsIme && frame.running)
        val transition = frame.web
        val method = if (mainOwnsIme && transition is HostImeWebDelivery.Start) {
            params.put("targetBottom", transition.targetBottomPx / density)
                .put("durationMs", transition.durationMs)
                .put("startedAtMs", transition.startedAtMs)
                .put("samples", org.json.JSONArray(transition.samples))
            "host/imeTransition"
        } else "host/imeAnimation"
        val message = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", method)
            .put("params", params)
            .toString()
        controller.postMessage(message)
    }
    fun postImeAnimation(frame: HostImeAnimationFrame) {
        // NativeOnly 只省去给网页的消息。原生整卡、小窗和焦点交还仍需最新实测值，
        // 不能在保存位置和更新原生控件前把中间帧过滤掉。
        ime.latest = frame
        controller.updateNativeComposerIme(frame)
        if (frame.web != HostImeWebDelivery.NativeOnly) postMainImeAnimation(frame)
    }
    LaunchedEffect(mainScreen == AgentViewportMainScreen.FOREGROUND_WITH_PANE_FOCUS) {
        // 键盘已打开时，切换焦点不保证产生新的系统 inset 帧。
        ime.latest?.let(::postMainImeAnimation)
    }

    WebUiScreen(
        controller = controller,
        modifier = modifier,
        url = webUiUrl,
        debugEnabled = BuildConfig.DEBUG,
        presentation = when (mainScreen) {
            AgentViewportMainScreen.ANDROID_RESIZE, AgentViewportMainScreen.BACKGROUND -> WebUiPresentation.BACKGROUND
            AgentViewportMainScreen.FOREGROUND, AgentViewportMainScreen.FOREGROUND_WITH_PANE_FOCUS,
            AgentViewportMainScreen.PREPARE_MINIMIZE -> WebUiPresentation.FOREGROUND
        },
        opaqueBackgroundColor = opaqueBackgroundColor,
        backNavigation = if (mainScreen == AgentViewportMainScreen.FOREGROUND) WEB_UI_BACK_NAVIGATION
            else WebUiBackNavigation.Disabled,
        onHostViewChanged = { view ->
            controller.bindNativeComposerHost(view)
            onHostViewChanged(view)
        },
        imeHandling = WebUiImeHandling.Host(::postImeAnimation),
    )
}

private class MainChatImeFrame {
    var latest: HostImeAnimationFrame? = null
}

/**
 * Web UI 的页面层级是固定的，返回键按层级逐级返回，而不是沿 WebView 浏览历史后退。
 * 入口由 web-ui 的 `lib/navigation/hostBack.ts` 安装，返回 false 表示已在根页面。
 */
private val WEB_UI_BACK_NAVIGATION = WebUiBackNavigation.Script("window.InfinityNavigation?.back() === true")
