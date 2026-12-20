package com.ririv.infinity.agentviewport

import android.util.Size
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.DisplayPane
import com.ririv.infinity.displaypane.DisplayPaneHost
import com.ririv.infinity.displaypane.DisplayPaneInteraction
import com.ririv.infinity.displaypane.RetainedDisplayPane
import com.ririv.infinity.displaypane.WebViewPaneLoadingState
import com.ririv.infinity.displaypane.WebViewPaneState
import com.ririv.infinity.displaypane.WaylandDisplayPane
import com.ririv.infinity.displaypane.AndroidDisplayPane
import com.ririv.infinity.displaypane.VirtualDisplayHostPane
import com.ririv.infinity.guibridge.WaylandClipboardMode
import com.ririv.infinity.guibridge.WaylandTouchMode
import com.ririv.infinity.viewportchrome.ViewportChromeScope
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffDirection
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class AgentViewportMainScreen { FOREGROUND, FOREGROUND_WITH_PANE_FOCUS, ANDROID_RESIZE, BACKGROUND, PREPARE_MINIMIZE }

private const val HeaderPlacementTimeoutMillis = 3_000L
private val ViewportInteractiveMinWidth = 160.dp
private val PreviewExpansionExtraWidth = 40.dp

private data class AgentViewportMinimizeFlight(val from: IntRect, val to: IntRect, val contentSize: IntSize)
private data class AgentViewportPreviewExpansion(val from: IntRect, val to: IntRect, val placement: AgentWindowPlacement)

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AgentViewportContainer(
    viewModel: AgentViewportViewModel,
    viewportHeader: AgentViewportHeaderUi,
    colors: AgentViewportWindowColors,
    waylandTouchMode: StateFlow<WaylandTouchMode>,
    browserHost: AgentBrowserWorkspacePort? = null,
    onBrowserStartupFailure: (BrowserSessionId, String) -> Unit = { _, _ -> },
    androidDisplayBackend: com.ririv.infinity.virtualdisplay.AndroidDisplayBackend? = null,
    onAndroidWindowHandoff: ((AgentViewportThreadId, AndroidDisplayTaskId, AndroidDisplayHandoffDirection) -> Unit)? = null,
    onAndroidImmersiveChanged: (Boolean) -> Unit = {},
    agentScreen: @Composable (AgentViewportMainScreen) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val browserToolbarAppearance by viewModel.browserToolbarAppearance.collectAsState()
    val visibleViewport = state.visibleViewport
    val windowTasks = state.visibleWindowTasks()
    val closeScope = rememberCoroutineScope()
    var closingWindow by remember { mutableStateOf(false) }
    val presentingAndroid = visibleViewport?.pane as? AgentViewportPane.Android
    val androidNotice = presentingAndroid?.noticeFor(presentingAndroid.selectedOffscreenTask)
    val fullViewport = visibleViewport?.takeIf { it.layout == AgentViewportLayout.FULLSCREEN }
    val windowed = visibleViewport?.takeIf { it.layout == AgentViewportLayout.WINDOWED }
    val previewVisible = fullViewport != null || windowed != null
    val zoom = if (visibleViewport != null && previewVisible &&
        visibleViewport.pane !is AgentViewportPane.Browser && visibleViewport.pane !is AgentViewportPane.DebugBrowser) {
        key(visibleViewport.threadId, visibleViewport.pane.toPaneKey(visibleViewport.threadId)) {
            rememberAgentViewportZoom(visibleViewport.layout, balancedEasing = visibleViewport.pane !is AgentViewportPane.Wayland)
        }
    } else null
    val resizing = zoom != null && (zoom.transition.currentState != visibleViewport?.layout || zoom.transition.isRunning)
    // 系统栏跟随已经落定的布局，不读取动画目标。
    val androidImmersive = presentingAndroid != null && zoom?.transition?.currentState == AgentViewportLayout.FULLSCREEN
    SideEffect { onAndroidImmersiveChanged(androidImmersive) }
    var previewHost by remember { mutableStateOf<View?>(null) }
    var paneFocused by remember { mutableStateOf(false) }
    var windowPlacement by remember(visibleViewport?.threadId) { mutableStateOf(AgentWindowPlacement()) }
    var zoomDragStart by remember(visibleViewport?.threadId) { mutableStateOf<AgentWindowPosition?>(null) }
    var gesture by remember(visibleViewport?.threadId) { mutableStateOf<AgentWindowGesture?>(null) }
    var resizeFeedback by remember(visibleViewport?.threadId) { mutableStateOf<AgentWindowCorner?>(null) }
    var windowTipX by remember(visibleViewport?.threadId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(visibleViewport?.layout, resizing) {
        if (visibleViewport?.layout != AgentViewportLayout.FULLSCREEN || !resizing) zoomDragStart = null
    }
    LaunchedEffect(visibleViewport?.layout) { gesture = null }
    val resizingCorner = (gesture as? AgentWindowGesture.Resize)?.corner
    val resizeHintAlpha = remember(visibleViewport?.threadId) { Animatable(0f) }
    LaunchedEffect(resizingCorner, visibleViewport?.layout) {
        when {
            visibleViewport?.layout != AgentViewportLayout.WINDOWED -> {
                resizeHintAlpha.snapTo(0f)
                resizeFeedback = null
            }
            resizingCorner != null -> {
                resizeHintAlpha.snapTo(1f)
                resizeFeedback = resizingCorner
            }
            resizeFeedback != null -> {
                delay(ResizeFeedbackMillis)
                resizeHintAlpha.animateTo(0f, tween(ResizeFadeMillis))
                resizeFeedback = null
            }
        }
    }
    DisposableEffect(previewHost) {
        val view = previewHost
        val observer = view?.viewTreeObserver
        val listener = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
            paneFocused = view?.hasFocus() == true
        }
        paneFocused = view?.hasFocus() == true
        observer?.addOnGlobalFocusChangeListener(listener)
        onDispose {
            if (observer?.isAlive == true) observer.removeOnGlobalFocusChangeListener(listener)
        }
    }
    val chromeState by viewModel.chrome.state.collectAsState()
    val browserScope = visibleViewport?.takeIf {
        previewVisible && (
        it.pane is AgentViewportPane.Browser || it.pane is AgentViewportPane.DebugBrowser
        )
    }?.let { ViewportChromeScope(it.threadId.value) }
    DisposableEffect(browserScope) {
        browserScope?.let(viewModel.chrome::activate)
        onDispose { browserScope?.let(viewModel.chrome::deactivate) }
    }
    val activePane = state.activeThreadId?.let { threadId ->
        state.workspaces[threadId]?.let { workspace ->
            ActivePane(threadId, workspace.pane)
        }
    }
    val paneCache = remember { mutableStateMapOf<AgentViewportPaneKey, RetainedDisplayPane>() }
    val retainedPanes = remember(state.workspaces) {
        state.workspaces.flatMap { (threadId, workspace) ->
            workspace.panes.all.map { ActivePane(threadId, it) }
        }
    }
    val retainedPaneKeys = remember(retainedPanes, state.waylandDisplays) {
        val workspaceKeys = retainedPanes.map { it.pane.toPaneKey(it.threadId) }
        val displayKeys = state.waylandDisplays.keys.map(AgentViewportPaneKey::Wayland)
        (workspaceKeys + displayKeys).toSet()
    }

    LaunchedEffect(retainedPaneKeys) {
        val removedKeys = paneCache.keys.filterNot(retainedPaneKeys::contains)
        removedKeys.forEach { key ->
            paneCache.remove(key)?.takeUnless { it is VncDisplayPane }?.dispose()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            paneCache.values.filterNot { it is VncDisplayPane }.forEach(DisplayPane::dispose)
            paneCache.clear()
        }
    }
    // 工具通道绑定到已创建的内容，不随前景 AndroidView 卸载。
    val uniquePanes = retainedPanes.distinctBy { it.pane.toPaneKey(it.threadId) }
    for (retained in uniquePanes) {
        val resourceKey = retained.pane.toPaneKey(retained.threadId)
        val resource = paneCache[resourceKey] ?: continue
        key(resourceKey) {
            AgentViewportRetainedBindings(retained.threadId, retained.pane, resource, viewModel, waylandTouchMode)
        }
    }
    val activeResource = activePane?.let { paneCache[it.pane.toPaneKey(it.threadId)] }
    val remoteBrowser = activeResource as? AgentBrowserWorkspacePage
    val browserReference = remoteBrowser?.windowReference?.collectAsState()?.value
    DisposableEffect(remoteBrowser) { onDispose { remoteBrowser?.hideWindow() } }
    val observedAndroidThread = state.activeThreadId
    val observedAndroid = observedAndroidThread?.let {
        state.workspaces[it]?.panes?.get(AgentViewportPaneKind.ANDROID) as? AgentViewportPane.Android
    }
    val androidPane = observedAndroid?.let {
        paneCache[it.toPaneKey(requireNotNull(observedAndroidThread))] as? AndroidDisplayPane
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(androidPane, observedAndroidThread, observedAndroid?.instanceId, lifecycle) {
        if (androidPane != null && observedAndroidThread != null && observedAndroid != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            androidPane.displayTasks.filterNotNull().collect {
                viewModel.updateAndroidTasks(observedAndroidThread, it, observedAndroid.instanceId)
            }
        }
    }
    val presentedPaneSize = activeResource?.presentedViewSize?.collectAsState()?.value?.let { IntSize(it.width, it.height) }
    val context = LocalContext.current
    val frameTraceRequest by viewModel.viewportFrameTrace.collectAsState()
    val activeTraceRequest = frameTraceRequest?.takeIf { it.threadId == visibleViewport?.threadId }
    val frameTrace = remember(activeTraceRequest) { activeTraceRequest?.let { AgentViewportFrameTrace() } }
    LaunchedEffect(frameTrace) {
        if (frameTrace != null) try {
            delay(11_000)
        } finally {
            viewModel.viewportFrameTrace.compareAndSet(activeTraceRequest, null)
            frameTrace.flush()
        }
    }
    val visiblePaneKey = visibleViewport?.let { it.pane.toPaneKey(it.threadId) }
    val windowMenu = remember(visiblePaneKey, visibleViewport?.layout) { InlineViewportWindowMenu() }
    var pendingMinimize by remember(visiblePaneKey, visibleViewport?.layout) {
        mutableStateOf<AgentViewportThreadId?>(null)
    }
    var browserZoom by remember(visiblePaneKey) { mutableStateOf<BrowserViewportZoomRequest?>(null) }
    var previewExpansion by remember(visiblePaneKey, visibleViewport?.layout) {
        mutableStateOf<AgentViewportPreviewExpansion?>(null)
    }
    var fullscreenHandoff by remember(visiblePaneKey) {
        mutableStateOf<AgentViewportFullscreenHandoff?>(null)
    }
    val fullscreenShot = fullscreenHandoff as? AgentViewportFullscreenHandoff.Showing
    val coverOpacity = remember(fullscreenShot) { Animatable(1f) }
    var targetMeasuredSize by remember(fullscreenShot) { mutableStateOf<IntSize?>(null) }
    val canRevealFullscreen by remember(zoom, fullscreenShot, presentedPaneSize) {
        derivedStateOf {
            fullscreenShot != null && zoom != null &&
                canRevealFullscreenFrame(zoom.fullscreenFraction(), targetMeasuredSize, presentedPaneSize)
        }
    }
    LaunchedEffect(fullscreenShot, canRevealFullscreen) {
        if (fullscreenShot != null && canRevealFullscreen) {
            coverOpacity.animateTo(0f, tween(FullscreenHandoffFadeMillis))
            fullscreenHandoff = null
        }
    }
    LaunchedEffect(fullscreenShot) {
        if (fullscreenShot != null) {
            // 首帧失败应明确终止操作；不因超时直接露出错误的旧画面。
            delay(3_000)
            val active = viewModel.state.value.visibleViewport
            if (fullscreenHandoff === fullscreenShot && active?.layout == AgentViewportLayout.FULLSCREEN &&
                active.pane.toPaneKey(active.threadId) == visiblePaneKey) {
                viewModel.setLayout(active.threadId, AgentViewportLayout.WINDOWED)
                fullscreenHandoff = null
                Toast.makeText(context, R.string.agent_viewport_fullscreen_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val activeOwner = activePane?.threadId
    DisposableEffect(activeOwner, activeResource) {
        val binding = if (activeOwner != null && activeResource != null) {
            viewModel.bindPaneSnapshot(activeOwner, activeResource::captureSnapshot)
        } else null
        onDispose {
            binding?.close()
            activeResource?.clearAgentPointer()
        }
    }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .union(WindowInsets.statusBarsIgnoringVisibility).union(WindowInsets.navigationBarsIgnoringVisibility)
    val systemGestures = WindowInsets.systemGestures
    var rootInWindow by remember { mutableStateOf(IntOffset.Zero) }
    var rootOnScreen by remember { mutableStateOf(IntOffset.Zero) }
    var minimizeFlight by remember(visibleViewport?.threadId) { mutableStateOf<AgentViewportMinimizeFlight?>(null) }
    var restoreOrigin by remember(visibleViewport?.threadId) { mutableStateOf<AgentViewportRestoreOrigin?>(null) }
    val flight = minimizeFlight
    val opening = restoreOrigin
    val minimizeProgress = remember(flight) { Animatable(0f) }
    val restoreProgress = remember(opening) { Animatable(0f) }
    LaunchedEffect(flight, visibleViewport?.layout) {
        if (flight != null && visibleViewport?.layout == AgentViewportLayout.MINIMIZED) {
            minimizeProgress.animateTo(1f, tween(ViewportZoomMillis, easing = FastOutSlowInEasing))
            minimizeFlight = null
        }
    }
    LaunchedEffect(opening, visibleViewport?.layout) {
        if (opening != null && windowed != null) {
            viewportHeader.dismiss(windowed.threadId)
            restoreProgress.animateTo(1f, tween(ViewportZoomMillis, easing = FastOutSlowInEasing))
            restoreOrigin = null
        } else if (opening != null && (fullViewport != null || restoreProgress.value > 0f)) {
            restoreOrigin = null
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().onGloballyPositioned {
        val origin = it.positionInWindow()
        rootInWindow = IntOffset(origin.x.roundToInt(), origin.y.roundToInt())
        val screen = it.positionOnScreen()
        if (screen.x.isFinite() && screen.y.isFinite()) rootOnScreen = IntOffset(screen.x.roundToInt(), screen.y.roundToInt())
    }) {
        val windowSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        val safeFrame = with(density) {
            viewportSafeFrame(
                windowSize,
                safeInsets.getLeft(this, direction), safeInsets.getTop(this),
                safeInsets.getRight(this, direction), safeInsets.getBottom(this),
            )
        }
        // Android 小窗和全屏共用画布比例；拖动外框不改变虚拟屏的渲染尺寸。
        val androidFullscreenFrame = viewportFullscreenFrame(windowSize, safeFrame, AgentViewportPaneKind.ANDROID, 0, 0)
        val androidCanvasSize = Size(androidFullscreenFrame.width, androidFullscreenFrame.height)
        val androidCanvasReady = androidCanvasSize.width > 0 && androidCanvasSize.height > 0
        val isAndroidViewport = visibleViewport?.pane?.kind == AgentViewportPaneKind.ANDROID
        if (isAndroidViewport && !androidCanvasReady) return@BoxWithConstraints
        if (androidCanvasReady) SideEffect {
            paneCache.values.filterIsInstance<AndroidDisplayPane>().forEach { it.updateFullscreenContentSize(androidCanvasSize) }
        }
        val hitSize = with(density) { AgentViewportGripHitSize.roundToPx() }
        val snap = with(density) {
            AgentViewportSnap(safeFrame, 34.dp.roundToPx())
        }
        val sizing = with(density) {
            val margin = 12.dp.roundToPx()
            // 小窗的角可拖动，不能落入 Android 的系统返回或主页手势区域。
            val left = maxOf(safeFrame.left + margin, systemGestures.getLeft(this, direction))
            val right = minOf(safeFrame.right - margin, constraints.maxWidth - systemGestures.getRight(this, direction))
            // 小窗避开主聊天标题区；把柄悬浮在窗内，不预留工具栏高度。
            val top = safeFrame.top + 48.dp.roundToPx()
            val bottom = minOf(safeFrame.bottom - margin, constraints.maxHeight - systemGestures.getBottom(this))
            AgentWindowSizing(
                safeArea = IntRect(left, top, maxOf(left, right), maxOf(top, bottom)),
                reference = when {
                    isAndroidViewport -> androidFullscreenFrame.size
                    browserReference != null -> IntSize(browserReference.width, browserReference.height)
                    else -> IntSize(280.dp.roundToPx(), 460.dp.roundToPx())
                },
                minimumWidth = 128.dp.roundToPx(),
                interactionWidth = ViewportInteractiveMinWidth.roundToPx(),
            )
        }
        val currentDrag = (gesture as? AgentWindowGesture.Move)?.drag
        val currentResize = (gesture as? AgentWindowGesture.Resize)?.takeIf { windowed != null }
        fun resizePlacement(resize: AgentWindowGesture.Resize) =
            sizing.resize(resize.startFrame, resize.corner, resize.current - resize.start)
        val currentPlacement = currentResize?.let(::resizePlacement) ?: windowPlacement
        val bounds = sizing.bounds(currentPlacement.size)
        // Android 预览在小窗和全屏都按同一块画布测量。只改外框和显示比例，不复制画面或切换内容尺寸。
        val baseContentSize = if (isAndroidViewport && androidNotice == null) androidFullscreenFrame.size
            else sizing.bounds(AgentWindowSize.Default).size
        val placingWindow = if (windowed != null && currentDrag != null) {
            bounds.move(currentPlacement.position, currentDrag.position - currentDrag.start)
        } else currentPlacement.position
        val windowOrigin = bounds.offset(placingWindow)
        val windowFrame = IntRect(windowOrigin, bounds.size)
        val windowAccess = sizing.access(windowFrame.width)
        val previewOnly = windowed != null && windowAccess == AgentWindowAccess.PREVIEW_ONLY
        val previewExpansionExtra = with(density) { PreviewExpansionExtraWidth.roundToPx() }
        fun expandPreview() {
            if (!previewOnly || gesture != null || previewExpansion != null || browserZoom != null) return
            val placement = sizing.expandPreview(windowFrame, previewExpansionExtra)
            val target = sizing.bounds(placement.size)
            val frame = IntRect(target.offset(placement.position), target.size)
            previewExpansion = AgentViewportPreviewExpansion(windowFrame, frame, placement)
            if (remoteBrowser != null) {
                browserZoom = BrowserViewportZoomRequest(BrowserViewportZoomDirection.EXPAND_PREVIEW, windowFrame, frame)
            }
        }
        LaunchedEffect(previewOnly) { if (previewOnly) windowMenu.clear() }
        val zoomWindowFrame = IntRect(bounds.offset(zoomDragStart ?: placingWindow), bounds.size)
        val navigation = WindowInsets.navigationBarsIgnoringVisibility
        val browserFrame = with(density) {
            viewportFullscreenFrame(
                windowSize, safeFrame, AgentViewportPaneKind.BROWSER,
                navigation.getLeft(this, direction), navigation.getRight(this, direction),
            )
        }
        if (browserFrame.width > 0 && browserFrame.height > 0) {
            for (retained in retainedPanes) {
                val browser = when (val pane = retained.pane) {
                    is AgentViewportPane.Browser -> pane
                    is AgentViewportPane.DebugBrowser -> AgentViewportPane.Browser(
                        BrowserSessionId("debug:${retained.threadId.value}"), AgentBrowserInitialContent.Url(pane.url),
                        pane.title, pane.browserState,
                    )
                    else -> continue
                }
                val paneKey = retained.pane.toPaneKey(retained.threadId)
                key(paneKey) {
                    LaunchedEffect(paneKey) {
                        try {
                            if (paneKey !in paneCache) {
                                paneCache[paneKey] = requireNotNull(browserHost) { "宿主未接入独立浏览器" }
                                    .open(retained.threadId, browser, Size(browserFrame.width, browserFrame.height))
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.e("AgentViewport", "无法启动浏览器会话", error)
                            viewModel.removeFailedBrowserSession(retained.threadId, browser.sessionId)
                            onBrowserStartupFailure(browser.sessionId, error.message ?: "无法启动浏览器会话")
                        }
                    }
                }
            }
        }
        val fullscreenFrame = if (isAndroidViewport) androidFullscreenFrame else with(density) {
            viewportFullscreenFrame(
                windowSize, safeFrame, visibleViewport?.pane?.kind,
                navigation.getLeft(this, direction), navigation.getRight(this, direction),
            )
        }
        val zoomSource = when (zoom?.transition?.currentState) {
            AgentViewportLayout.FULLSCREEN -> fullscreenFrame
            AgentViewportLayout.WINDOWED -> IntRect(zoomWindowFrame.topLeft, baseContentSize)
            else -> null
        }
        val drawZoom = resizing && zoomSource != null && zoomWindowFrame.width > 0 && zoomWindowFrame.height > 0 &&
            fullscreenFrame.width > 0 && fullscreenFrame.height > 0
        val androidLiveResize = isAndroidViewport && drawZoom
        val browserMove = browserZoom
        val browserFrameReady = browserMove != null && presentedPaneSize == browserMove.to.size
        val restoreFrame = opening?.takeIf { windowed != null && windowFrame.width > 0 && windowFrame.height > 0 }
            ?.frameInWindow?.translate(-rootInWindow)
        val localExpansion = previewExpansion?.takeIf { remoteBrowser == null }
        val expansionProgress = remember(localExpansion) { Animatable(0f) }
        val movingWindow = drawZoom || restoreFrame != null || fullscreenShot != null || browserMove != null || localExpansion != null
        LaunchedEffect(localExpansion) {
            if (localExpansion == null) return@LaunchedEffect
            expansionProgress.animateTo(1f, tween(ViewportZoomMillis, easing = LiveViewportZoomEasing))
            if (previewExpansion === localExpansion) {
                windowPlacement = localExpansion.placement
                previewExpansion = null
            }
        }
        LaunchedEffect(browserFrameReady, browserMove) {
            if (browserFrameReady && browserZoom === browserMove) {
                frameTrace?.record("browserReveal", "presented=$presentedPaneSize")
                if (browserMove?.direction == BrowserViewportZoomDirection.EXPAND_PREVIEW) {
                    // 纹理和输入边界都已完成交接，才提交可操作的小窗布局。
                    previewExpansion?.let { windowPlacement = it.placement }
                    previewExpansion = null
                }
                browserZoom = null
            }
        }
        LaunchedEffect(browserMove) {
            if (browserMove != null && visibleViewport != null) {
                delay(3_000)
                if (browserZoom === browserMove) {
                    viewModel.setLayout(visibleViewport.threadId, browserMove.source)
                    if (browserMove.direction == BrowserViewportZoomDirection.EXPAND_PREVIEW) previewExpansion = null
                    browserZoom = null
                    Toast.makeText(context, R.string.agent_viewport_browser_resize_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (frameTrace != null) TraceAgentViewportFrames(frameTrace, context.activity(), previewHost) {
            "mode=${visibleViewport?.layout} moving=$movingWindow immersive=$androidImmersive androidLiveResize=$androidLiveResize p=${zoom?.fullscreenFraction()} " +
                "root=${rootOnScreen.x},${rootOnScreen.y} safe=${safeFrame.traceEdges()} " +
                "small=${windowFrame.traceEdges()} full=${fullscreenFrame.traceEdges()} " +
                "projected=${viewportZoomFrame(zoomWindowFrame, fullscreenFrame, zoom?.fullscreenFraction() ?: 0f).traceEdges()} " +
                "presented=${presentedPaneSize?.width}x${presentedPaneSize?.height}"
        }
        val resizeInput = agentWindowResizeInput(
            threadId = windowed?.threadId?.takeUnless { movingWindow },
            frame = windowFrame.takeIf { windowed != null && !movingWindow },
            onStart = { corner, point ->
                if (gesture != null) false else {
                    gesture = AgentWindowGesture.Resize(corner, windowFrame, point, point)
                    true
                }
            },
            onMove = { point ->
                (gesture as? AgentWindowGesture.Resize)?.let { gesture = it.copy(current = point) }
            },
            onFinish = { confirmed ->
                (gesture as? AgentWindowGesture.Resize)?.let { resize ->
                    if (confirmed) windowPlacement = resizePlacement(resize)
                    gesture = null
                }
            },
            onStep = { direction -> if (gesture == null) windowPlacement = sizing.step(windowFrame, direction) },
        )
        val headerPlacement = visibleViewport?.let { viewportHeader.placementFor(it.threadId) }
            ?.let { it.copy(frame = it.frame.translate(-rootInWindow)) }
        val headerFrame = headerPlacement?.frame
        val exiting = flight?.takeIf { visibleViewport?.layout == AgentViewportLayout.MINIMIZED }
        fun changeViewportLayout(threadId: AgentViewportThreadId, target: AgentViewportLayout, minimizeTarget: IntRect?) {
            frameTrace?.record("layoutRequest", "from=${visibleViewport?.layout} to=$target")
            if (target == AgentViewportLayout.FULLSCREEN && windowed != null && !isAndroidViewport) {
                if (fullscreenHandoff != null) return
                if (activeResource == null) {
                    Toast.makeText(context, R.string.agent_viewport_fullscreen_failed, Toast.LENGTH_SHORT).show()
                    return
                }
                val request = AgentViewportFullscreenHandoff.Capturing()
                fullscreenHandoff = request
                val from = windowFrame
                val receive: (android.graphics.Bitmap?) -> Unit = { bitmap ->
                    val current = viewModel.state.value.visibleViewport
                    if (fullscreenHandoff !== request || current?.layout != AgentViewportLayout.WINDOWED ||
                        current.threadId != threadId || current.pane.toPaneKey(threadId) != visiblePaneKey) {
                        bitmap?.recycle()
                        if (fullscreenHandoff === request) fullscreenHandoff = null
                    } else if (bitmap == null) {
                        fullscreenHandoff = null
                        Toast.makeText(context, R.string.agent_viewport_fullscreen_failed, Toast.LENGTH_SHORT).show()
                    } else {
                        fullscreenHandoff = AgentViewportFullscreenHandoff.Showing(bitmap, from)
                        if (!viewModel.setLayout(threadId, target)) fullscreenHandoff = null
                    }
                }
                captureFullscreenSource(context, from, rootInWindow, receive)
                return
            }
            // 返回、收起和缩小可打断放大；不能让等待首帧的旧请求把窗口重新展开。
            fullscreenHandoff = null
            minimizeFlight = minimizeTarget?.let { destination ->
                val from = if (windowed != null) windowFrame
                else fullscreenFrame
                AgentViewportMinimizeFlight(from, destination, if (windowed != null) baseContentSize else from.size)
                    .takeIf { from.width > 0 && from.height > 0 }
            }
            viewModel.setLayout(threadId, target)
        }

        fun requestLayout(threadId: AgentViewportThreadId, target: AgentViewportLayout) {
            val current = viewModel.state.value.visibleViewport ?: return
            if (current.threadId != threadId || current.layout == target) return
            val minimizeTarget = if (target == AgentViewportLayout.MINIMIZED) {
                // 标题栏只接受当前会话报告的真实槽位；没有恢复入口时不隐藏现有窗口。
                headerFrame ?: run { pendingMinimize = threadId; return }
            } else null
            pendingMinimize = null
            val direction = BrowserViewportZoomDirection.entries.firstOrNull { it.source == current.layout && it.target == target }
            val from = if (current.layout == AgentViewportLayout.WINDOWED) windowFrame else fullscreenFrame
            val destination = when (target) {
                AgentViewportLayout.FULLSCREEN -> fullscreenFrame
                AgentViewportLayout.WINDOWED -> windowFrame
                AgentViewportLayout.MINIMIZED -> minimizeTarget
            }
            val browserOwnsPicture = remoteBrowser?.presentedViewSize?.value != null
            if (remoteBrowser != null && direction != null && destination != null &&
                (target != AgentViewportLayout.MINIMIZED || browserOwnsPicture)) {
                if (browserZoom != null) return
                frameTrace?.record("browserZoomRequested", "from=$from target=$target")
                if (viewModel.setLayout(threadId, target)) {
                    browserZoom = BrowserViewportZoomRequest(direction, from, destination)
                }
                return
            }
            browserZoom = null
            changeViewportLayout(threadId, target, minimizeTarget)
        }

        val awaitingMinimize = pendingMinimize
        LaunchedEffect(awaitingMinimize, headerFrame) {
            if (awaitingMinimize != null && headerFrame != null) requestLayout(awaitingMinimize, AgentViewportLayout.MINIMIZED)
        }
        LaunchedEffect(awaitingMinimize) {
            if (awaitingMinimize == null) return@LaunchedEffect
            delay(HeaderPlacementTimeoutMillis)
            pendingMinimize = null
            Toast.makeText(context, R.string.agent_viewport_minimize_failed, Toast.LENGTH_SHORT).show()
        }

        val layout = visibleViewport?.layout
        val restingCenter = when (layout) {
            AgentViewportLayout.FULLSCREEN -> viewportNotchCenter(safeFrame, hitSize)
            AgentViewportLayout.WINDOWED -> viewportNotchCenter(windowFrame, hitSize)
            else -> IntOffset.Zero
        }
        val gripCenter = snap.clampHandle(Offset(restingCenter.x.toFloat(), restingCenter.y.toFloat()), hitSize)
        val gripFrame = IntRect(gripCenter - IntOffset(hitSize / 2, hitSize / 2), IntSize(hitSize, hitSize))
        // 预览整面是移动把手，不继承「…」把手拖到边缘时的全屏或最小化动作。
        fun moveTarget(point: Offset) = if (previewOnly) AgentViewportDrop.Free else snap.target(point, headerFrame)
        fun beginMove(point: Offset) {
            if (gesture == null) gesture = AgentWindowGesture.Move(AgentViewportDrag(point, point, moveTarget(point)))
        }
        fun updateMove(point: Offset) {
            (gesture as? AgentWindowGesture.Move)?.let {
                gesture = AgentWindowGesture.Move(it.drag.copy(position = point, target = moveTarget(point)))
            }
        }
        fun cancelMove() {
            if (gesture is AgentWindowGesture.Move) gesture = null
        }
        fun finishMove(threadId: AgentViewportThreadId) {
            val move = (gesture as? AgentWindowGesture.Move)?.drag ?: return
            when (move.target) {
                AgentViewportDrop.Fullscreen -> {
                    if (windowed != null) zoomDragStart = placingWindow
                    requestLayout(threadId, AgentViewportLayout.FULLSCREEN)
                }
                is AgentViewportDrop.Header -> requestLayout(threadId, AgentViewportLayout.MINIMIZED)
                AgentViewportDrop.Free -> when {
                    windowed != null -> windowPlacement = windowPlacement.copy(
                        position = bounds.move(windowPlacement.position, move.position - move.start),
                    )
                    move.position.y - move.start.y >= with(density) { 36.dp.toPx() } -> {
                        windowPlacement = windowPlacement.copy(position = bounds.positionAt(move.position - Offset(
                            bounds.size.width / 2f, hitSize / 2f,
                        )))
                        requestLayout(threadId, AgentViewportLayout.WINDOWED)
                    }
                }
            }
            gesture = null
        }
        fun closeActiveWindow(threadId: AgentViewportThreadId, target: AgentViewportCloseTarget) {
            if (closingWindow) return
            closingWindow = true
            closeScope.launch {
                try {
                    if (!viewModel.closeWindow(threadId, target)) {
                        Toast.makeText(context, R.string.agent_viewport_close_failed, Toast.LENGTH_SHORT).show()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("AgentViewport", "关闭当前窗口失败", error)
                    Toast.makeText(context, R.string.agent_viewport_close_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    closingWindow = false
                }
            }
        }
        suspend fun preparePrimaryHandoff(): (() -> Unit)? {
            val readFrom = androidPane ?: return null
            val execute = onAndroidWindowHandoff ?: return null
            val fresh = try { readFrom.readDisplayTasks() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                android.util.Log.w("AgentViewport", "无法读取当前副屏任务", error)
                Toast.makeText(context, R.string.agent_viewport_handoff_failed, Toast.LENGTH_SHORT).show()
                return null
            } ?: return null
            val current = viewModel.state.value.visibleViewport ?: return null
            if (current.pane.toPaneKey(current.threadId) != visiblePaneKey) return null
            val currentPane = current.pane as? AgentViewportPane.Android ?: return null
            val id = currentPane.observeTasks(fresh).primaryHandoffTask()
            viewModel.updateAndroidTasks(current.threadId, fresh, currentPane.instanceId)
            return id?.let { task -> { execute(current.threadId, task, AndroidDisplayHandoffDirection.TO_PRIMARY) } }
        }
        val showRemote = remoteBrowser != null &&
            (previewVisible || browserMove != null) && visibleViewport != null && windowTasks != null &&
            (!movingWindow || browserMove != null)
        if (showRemote && remoteBrowser != null && visibleViewport != null && windowTasks != null) {
            fun IntRect.screen() = android.graphics.Rect(left + rootOnScreen.x, top + rootOnScreen.y,
                right + rootOnScreen.x, bottom + rootOnScreen.y)
            fun Offset.local() = this - Offset(rootOnScreen.x.toFloat(), rootOnScreen.y.toFloat())
            val selectedFrame = browserMove?.to ?: if (windowed != null) windowFrame else fullscreenFrame
            if (selectedFrame.width > 0 && selectedFrame.height > 0) SideEffect {
                val projection = AgentBrowserWindowProjection(selectedFrame.screen(),
                    colors.surface.toArgb(),
                    safeFrame.screen(), gripFrame.screen(),
                    visibleViewport.layout, browserToolbarAppearance.takeIf { fullViewport != null && chromeState.browserBarVisible },
                    !movingWindow && currentResize == null && !previewOnly,
                    visibleViewport.threadId, windowTasks.windows.map { task ->
                        AgentBrowserWindowTask(task.id.browserWireKey(), task.kind.name, task.title, task.icon)
                    }, windowTasks.focused?.browserWireKey(), when {
                        currentResize != null -> AgentBrowserWindowGesture.Resizing(currentResize.corner)
                        previewOnly && currentDrag != null -> AgentBrowserWindowGesture.MovingPreview
                        else -> null
                    },
                    previewOnly,
                    browserMove?.let { AgentBrowserWindowTransition(it.direction, it.from.screen()) })
                remoteBrowser.present(projection) { action ->
                    when (action) {
                        is AgentBrowserWindowAction.SelectTask -> windowTasks.windows.firstOrNull { it.id.browserWireKey() == action.key }
                            ?.let { task -> closeScope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                viewModel.selectTask(visibleViewport.threadId, task.id)
                            } } }
                        is AgentBrowserWindowAction.Layout -> requestLayout(visibleViewport.threadId, action.value)
                        AgentBrowserWindowAction.Close -> visibleViewport.closeTarget()?.let { closeActiveWindow(visibleViewport.threadId, it) }
                        is AgentBrowserWindowAction.DragStart -> beginMove(action.position.local())
                        is AgentBrowserWindowAction.DragMove -> updateMove(action.position.local())
                        AgentBrowserWindowAction.DragEnd -> finishMove(visibleViewport.threadId)
                        AgentBrowserWindowAction.CancelDrag -> cancelMove()
                        is AgentBrowserWindowAction.ResizeStart -> if (windowed != null && gesture == null) {
                            val position = action.position.local()
                            gesture = AgentWindowGesture.Resize(action.corner, windowFrame, position, position)
                        }
                        is AgentBrowserWindowAction.ResizeMove -> (gesture as? AgentWindowGesture.Resize)?.let {
                            gesture = it.copy(current = action.position.local())
                        }
                        is AgentBrowserWindowAction.ResizeEnd -> (gesture as? AgentWindowGesture.Resize)?.let {
                            if (action.confirmed) windowPlacement = resizePlacement(it)
                            gesture = null
                        }
                        is AgentBrowserWindowAction.ResizeStep -> if (gesture == null) windowPlacement = sizing.step(windowFrame, action.direction)
                        AgentBrowserWindowAction.ExpandPreview -> expandPreview()
                        is AgentBrowserWindowAction.Tip -> windowTipX = action.x?.minus(rootOnScreen.x)
                    }
                }
            }
        } else SideEffect { remoteBrowser?.hideWindow() }

        // 四角拖动在宿主层仲裁，不能被右上角窗口操作按钮的命中区挡住。
        Box(Modifier.fillMaxSize().then(resizeInput).dismissInlineViewportWindowMenu(windowMenu)) {
            // 背景铺满宿主；副屏内容、触摸和动画终点共用留出底部安全区的外框。
            if (fullViewport != null || androidLiveResize) Box(Modifier.matchParentSize().zIndex(1f).background(colors.surface))
            val androidNavigationHeight = windowSize.height - safeFrame.bottom
            if (fullViewport?.pane is AgentViewportPane.Android && androidNavigationHeight > 0) {
                Box(Modifier.zIndex(1.1f).absoluteOffset { IntOffset(0, safeFrame.bottom) }
                    .size(with(density) { windowSize.width.toDp() }, with(density) { androidNavigationHeight.toDp() })
                    .background(colors.androidNavigationSurface))
            }
            // 实时浏览器窗口就绪后，聊天界面不再绘制同尺寸占位。
            val paintRetainedPane = browserMove == null && (!showRemote || presentedPaneSize == null || movingWindow)
            if (windowed != null && !paintRetainedPane && windowTipX != null) {
                Box(Modifier.zIndex(1f).absoluteOffset { windowOrigin }
                    .size(with(density) { windowFrame.width.toDp() }, with(density) { windowFrame.height.toDp() })
                    .agentViewportBubbleTip((windowTipX!! - windowOrigin.x).toFloat()))
            }
            if (paintRetainedPane && activePane != null && (previewVisible || exiting != null) &&
                (activePane.pane !is AgentViewportPane.Android || androidCanvasReady)) {
                // 呈现形态只调整同一个 Pane 的外框，不重建原生 View 或副屏会话。
                val preparingFullscreen = fullscreenShot != null && fullViewport != null
                val showInlineActions = !showRemote && !movingWindow && !previewOnly && exiting == null && visibleViewport != null
                val frame = when {
                    localExpansion != null -> Modifier.agentViewportZoomFrame(
                        IntRect(localExpansion.from.topLeft, baseContentSize), localExpansion.from, localExpansion.to,
                        { expansionProgress.value }, colors.surface, toCorner = AgentBubbleCornerRadius,
                    )
                    restoreFrame != null -> Modifier.agentViewportZoomFrame(
                        IntRect(windowFrame.topLeft, baseContentSize), restoreFrame, windowFrame, { restoreProgress.value }, colors.surface,
                        fromCorner = MinimizedPreviewCorner, toCorner = AgentBubbleCornerRadius,
                    )
                    // 旧画面遮住转场时，活画从第一帧就按全屏尺寸排版；结束时只换外框，不再改测量尺寸。
                    drawZoom && preparingFullscreen && zoom != null && fullscreenShot != null -> Modifier.agentViewportZoomFrame(
                        fullscreenFrame, fullscreenShot.from, fullscreenFrame, zoom::fullscreenFraction, colors.surface,
                    )
                    drawZoom && isAndroidViewport && androidNotice == null && zoom != null -> Modifier.agentViewportLiveZoomFrame(
                        zoomWindowFrame, fullscreenFrame, zoom::fullscreenFraction, colors.surface, density, frameTrace,
                    )
                    drawZoom && zoom != null && zoomSource != null -> Modifier.agentViewportZoomFrame(
                        zoomSource, zoomWindowFrame, fullscreenFrame, zoom::fullscreenFraction, colors.surface,
                        anchor = if (isAndroidViewport) ViewportZoomAnchor.TOP_RIGHT else ViewportZoomAnchor.TOP_CENTER,
                    )
                    exiting != null -> Modifier.zIndex(1f).absoluteOffset { exiting.from.topLeft }
                        .size(with(density) { exiting.from.width.toDp() }, with(density) { exiting.from.height.toDp() })
                        .graphicsLayer {
                            val fraction = minimizeProgress.value
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = (exiting.to.left - exiting.from.left) * fraction
                            translationY = (exiting.to.top - exiting.from.top) * fraction
                            scaleX = 1f + (exiting.to.width.toFloat() / exiting.from.width - 1f) * fraction
                            scaleY = 1f + (exiting.to.height.toFloat() / exiting.from.height - 1f) * fraction
                            alpha = 1f - fraction * fraction
                            clip = true
                            shape = AgentWindowShape
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                        }
                        .agentViewportWindowContent(exiting.contentSize, exiting.from.size)
                    windowed != null -> Modifier.zIndex(1f).absoluteOffset { windowOrigin }
                        .size(with(density) { bounds.size.width.toDp() }, with(density) { bounds.size.height.toDp() })
                        .agentViewportBubbleFrame(windowTipX?.let { (it - windowOrigin.x).toFloat() })
                    // 全屏活画必须留在转场图下方、聊天页上方，淡出的是转场图，不是整个副屏。
                    else -> Modifier.zIndex(1f).absoluteOffset { fullscreenFrame.topLeft }
                        .size(with(density) { fullscreenFrame.width.toDp() }, with(density) { fullscreenFrame.height.toDp() })
                        .clipToBounds()
                        .background(colors.surface)
                }
                val canInteract = !(
                    movingWindow || exiting != null || currentResize != null ||
                    previewOnly
                )
                // 卡片只遮住画面，保留原生显示绑定便于切回。遮住时不能把触摸传给副屏上的另一个窗口。
                val interaction = if (canInteract && androidNotice == null) DisplayPaneInteraction.INTERACTIVE
                    else DisplayPaneInteraction.PREVIEW_ONLY
                val reportTargetSize = preparingFullscreen
                Box(frame) {
                    // Android 和 VNC 视图按实际小窗尺寸绘制并映射输入，画面与触点才能共用坐标系。
                    val scaleContent = windowed != null && !movingWindow && exiting == null &&
                        !isAndroidViewport && activePane.pane !is AgentViewportPane.Vnc
                    Box(if (scaleContent) Modifier.matchParentSize().agentViewportWindowContent(baseContentSize, windowFrame.size)
                        else Modifier.fillMaxSize()) {
                        AgentViewportPaneHost(
                            activePane = activePane,
                            viewModel = viewModel,
                            androidDisplayBackend = androidDisplayBackend,
                            androidCanvasSize = androidCanvasSize,
                            waylandTouchMode = waylandTouchMode.value,
                            paneCache = paneCache,
                            onHostViewChanged = { previewHost = it },
                            interaction = interaction,
                            modifier = Modifier.fillMaxSize()
                                .then(if (androidNotice != null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
                                .then(if (reportTargetSize) Modifier.onSizeChanged { targetMeasuredSize = it } else Modifier),
                        )
                        if (androidNotice != null && visibleViewport != null) {
                            AndroidViewportNoticeCard(
                                notice = androidNotice,
                                colors = colors,
                                enabled = canInteract,
                                restore = onAndroidWindowHandoff?.let { handoff ->
                                    { handoff(visibleViewport.threadId, androidNotice.id, AndroidDisplayHandoffDirection.TO_ORIGIN) }
                                },
                                dismiss = { viewModel.dismissClosedAndroidTask(visibleViewport.threadId, androidNotice.id) },
                            )
                        }
                    }
                    if (!showRemote && windowed != null && previewOnly && !movingWindow && currentResize == null) {
                        Box(Modifier.matchParentSize().viewportPreviewGestures(
                            threadId = windowed.threadId,
                            onExpand = ::expandPreview,
                            onDragStart = ::beginMove,
                            onDragMove = ::updateMove,
                            onDragEnd = { finishMove(windowed.threadId) },
                            onDragCancel = ::cancelMove,
                        ))
                    }
                    if (showInlineActions && visibleViewport != null) {
                        val shell = if (windowed != null) windowFrame else fullscreenFrame
                        val target = visibleViewport.closeTarget()?.takeUnless { closingWindow }
                        InlineViewportWindowActions(
                            menu = windowMenu,
                            layout = visibleViewport.layout,
                            shell = shell,
                            systemSafe = safeFrame,
                            grip = gripFrame,
                            captureBackdrop = { callback -> captureFullscreenSource(context, shell, rootInWindow, callback) },
                            snapshotKey = visiblePaneKey,
                            prepareHandoff = ::preparePrimaryHandoff,
                            resize = { requestLayout(visibleViewport.threadId, it) },
                            close = target?.let {
                                val label = when {
                                    it is AgentViewportCloseTarget.ClosedAndroidTask -> R.string.agent_viewport_android_task_dismiss
                                    it is AgentViewportCloseTarget.Pane && it.pane is AgentViewportPane.Wayland ->
                                        R.string.agent_viewport_close_linux_display
                                    else -> R.string.agent_viewport_close
                                }
                                AgentWindowCloseControl(label) { closeActiveWindow(visibleViewport.threadId, it) }
                            },
                            frameTrace = frameTrace,
                        )
                    }
                }
            }
            if (restoreFrame != null && opening?.bitmap != null) {
                AgentViewportRestoreThumbnail(opening.bitmap, restoreFrame, windowFrame, fitCanvas = remoteBrowser != null) { restoreProgress.value }
            }
            if (fullscreenShot != null && fullViewport != null && zoom != null) {
                AgentViewportFullscreenCover(fullscreenShot, fullscreenFrame, zoom::fullscreenFraction,
                    coverOpacity::value, colors.surface, fitCanvas = remoteBrowser != null)
            }

            key("agent-screen") {
                agentScreen(when {
                    androidLiveResize -> AgentViewportMainScreen.ANDROID_RESIZE
                    fullViewport != null && awaitingMinimize != null -> AgentViewportMainScreen.PREPARE_MINIMIZE
                    fullViewport != null && !drawZoom -> AgentViewportMainScreen.BACKGROUND
                    windowed != null && paneFocused -> AgentViewportMainScreen.FOREGROUND_WITH_PANE_FOCUS
                    else -> AgentViewportMainScreen.FOREGROUND
                })
            }

            // 任务栏和跟手提示可伸出外壳，单独放在宿主层；Android 的窗口按钮在外壳内部。
            if (visibleViewport != null && windowTasks != null && !movingWindow) {
                val layout = visibleViewport.layout
                currentDrag?.takeUnless { movingWindow }?.let { gesture ->
                    val faceSize = with(density) {
                        IntSize(GripDotFaceSize.roundToPx(), GripDotFaceSize.roundToPx())
                    }
                    val ghostSize = with(density) { IntSize(DragGhostWidth.roundToPx(), DragGhostHeight.roundToPx()) }
                    val faceCenter = gripCenter - IntOffset(0, with(density) { GripFaceRise.roundToPx() })
                    snap.dragGhostCenter(gesture.position, faceCenter, faceSize, ghostSize)?.let { center ->
                        AgentViewportDragGhost(
                            modifier = Modifier.zIndex(4f).absoluteOffset {
                                center - IntOffset(ghostSize.width / 2, ghostSize.height / 2)
                            },
                        )
                    }
                }
                val dropTarget = currentDrag?.target?.takeUnless { movingWindow }
                val preview = dropTarget?.let { snap.preview(it, fullscreenFrame) }
                if (preview != null) {
                    val shape = if (dropTarget is AgentViewportDrop.Header) androidx.compose.foundation.shape.CircleShape
                    else AgentWindowShape
                    Box(
                        Modifier.zIndex(2.5f).absoluteOffset { preview.topLeft }
                            .size(with(density) { preview.width.toDp() }, with(density) { preview.height.toDp() })
                            .shadow(12.dp, shape, clip = false)
                            .background(Color(0x443582F3), shape).border(1.dp, Color(0x993582F3), shape),
                    )
                }
                if (!showRemote && browserMove == null && !previewOnly) AgentDesktopControls(
                    layout = layout,
                    previewSource = source@ { task ->
                        val id = task.id
                        val pane = state.workspaces[visibleViewport.threadId]?.panes?.get(task.kind)
                            ?: return@source null
                        // Wayland 只提供共享输出快照；不能把当前画面冒充未激活窗口的预览。
                        val canPreview = when (id) {
                            is AgentViewportTaskId.LinuxWindow -> pane is AgentViewportPane.Wayland &&
                                state.waylandDisplays[pane.displayId]?.focus == AgentDisplayWindowFocus.Focused(id.windowId)
                            is AgentViewportTaskId.AndroidTask -> pane is AgentViewportPane.Android &&
                                pane.selectedOffscreenTask == null && pane.tasks?.focused == id.taskId
                            is AgentViewportTaskId.Pane -> true
                        }
                        if (canPreview) paneCache[pane.toPaneKey(visibleViewport.threadId)] else null
                    },
                    tasks = windowTasks,
                    safeFrame = safeFrame,
                    gripFrame = gripFrame,
                    headerPlacement = headerPlacement,
                    headerMenuOpen = viewportHeader.isOpen(visibleViewport.threadId),
                    headerBubbleColors = colors.headerBubble,
                    onOpenHeader = { viewportHeader.open(visibleViewport.threadId) },
                    onDismissHeader = { viewportHeader.dismiss(visibleViewport.threadId) },
                    actionAnchor = when (layout) {
                        AgentViewportLayout.FULLSCREEN -> AgentWindowActionAnchor.Fullscreen
                        AgentViewportLayout.WINDOWED -> AgentWindowActionAnchor.Windowed(windowFrame)
                        AgentViewportLayout.MINIMIZED -> null
                    },
                    selectWindow = viewModel::selectTask,
                    openInlineWindowActions = windowMenu::open,
                    showViewportGrip = !windowMenu.isActive,
                    restorePreview = { origin ->
                        val active = viewModel.state.value.visibleViewport
                        if (active?.threadId == visibleViewport.threadId && active.layout == AgentViewportLayout.MINIMIZED &&
                            viewModel.setLayout(visibleViewport.threadId, AgentViewportLayout.WINDOWED)
                        ) {
                            viewportHeader.dismiss(visibleViewport.threadId)
                            restoreOrigin = origin
                        }
                    },
                    onDragStart = ::beginMove,
                    onDragMove = ::updateMove,
                    onDragEnd = { finishMove(visibleViewport.threadId) },
                    onDragCancel = ::cancelMove,
                    onWindowTip = { windowTipX = it },
                    modifier = Modifier.fillMaxSize().zIndex(3f),
                )
                if (windowed != null && !showRemote && !movingWindow) AgentWindowResizeOverlay(windowFrame, windowAccess, resizingCorner ?: resizeFeedback) {
                    if (resizingCorner != null) 1f else resizeHintAlpha.value
                }
            }
            BackHandler(enabled = windowMenu.isActive || movingWindow || fullViewport != null || (windowed != null && paneFocused)) {
                if (windowMenu.isActive) {
                    windowMenu.dismiss()
                    return@BackHandler
                }
                if (movingWindow) return@BackHandler
                if (windowed != null) {
                    previewHost?.clearFocus()
                } else {
                    val pane = activePane?.let { paneCache[it.pane.toPaneKey(it.threadId)] }
                    if (pane?.handleBack() != true) viewModel.handleBack()
                }
            }
        }
    }
}

@Composable
private fun AgentViewportPaneHost(
    activePane: ActivePane,
    viewModel: AgentViewportViewModel,
    androidDisplayBackend: com.ririv.infinity.virtualdisplay.AndroidDisplayBackend?,
    androidCanvasSize: Size,
    waylandTouchMode: WaylandTouchMode,
    paneCache: MutableMap<AgentViewportPaneKey, RetainedDisplayPane>,
    onHostViewChanged: (View?) -> Unit,
    interaction: DisplayPaneInteraction,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pane = when (val descriptor = activePane.pane) {
        is AgentViewportPane.Browser, is AgentViewportPane.DebugBrowser ->
            paneCache[descriptor.toPaneKey(activePane.threadId)] ?: return
        is AgentViewportPane.Vnc -> {
            val key = descriptor.toPaneKey(activePane.threadId)
            paneCache[key] ?: viewModel.vncPane(activePane.threadId, descriptor)?.also { paneCache[key] = it } ?: return
        }
        else -> retainedViewportPane(activePane, androidDisplayBackend, androidCanvasSize, waylandTouchMode, context, paneCache)
    }
    val content = if (pane is VirtualDisplayHostPane) pane.content else pane

    if (content is WaylandDisplayPane) {
        val wayland = activePane.pane as AgentViewportPane.Wayland
        val host = pane as VirtualDisplayHostPane
        val sharingActive = wayland.clipboardSharing == AgentWaylandClipboardSharing.ENABLED
        SideEffect { content.setClipboardSharingActive(sharingActive, host.previewHasWindowFocus) }
        DisposableEffect(content) {
            onDispose { content.setClipboardSharingActive(false, previewFocused = false) }
        }
    }

    DisplayPaneHost(
        pane = pane,
        modifier = modifier,
        disposePaneOnDetach = false,
        onHostViewChanged = onHostViewChanged,
        interaction = interaction,
    )
}

/** The browser session and its preview share the same retained pane. */
private fun retainedViewportPane(
    activePane: ActivePane,
    androidDisplayBackend: com.ririv.infinity.virtualdisplay.AndroidDisplayBackend?,
    androidCanvasSize: Size,
    waylandTouchMode: WaylandTouchMode,
    context: android.content.Context,
    paneCache: MutableMap<AgentViewportPaneKey, RetainedDisplayPane>,
): RetainedDisplayPane = paneCache.getOrPut(activePane.pane.toPaneKey(activePane.threadId)) {
    createPane(activePane.pane, androidDisplayBackend, androidCanvasSize, waylandTouchMode, context)
}

internal val AgentViewportPane.title: String
    get() = when (this) {
        is AgentViewportPane.Android -> title
        is AgentViewportPane.Browser -> title
        is AgentViewportPane.DebugBrowser -> title
        is AgentViewportPane.Wayland -> title
        is AgentViewportPane.Vnc -> target.host
    }

private data class ActivePane(
    val threadId: AgentViewportThreadId,
    val pane: AgentViewportPane,
)

private sealed interface AgentViewportPaneKey {
    data class Android(val threadId: AgentViewportThreadId, val instanceId: java.util.UUID) : AgentViewportPaneKey
    data class Browser(
        val threadId: AgentViewportThreadId,
        val sessionId: String,
    ) : AgentViewportPaneKey

    data class DebugBrowser(
        val threadId: AgentViewportThreadId,
    ) : AgentViewportPaneKey

    data class Vnc(val instanceId: java.util.UUID) : AgentViewportPaneKey

    data class Wayland(
        val displayId: AgentDisplayId,
    ) : AgentViewportPaneKey
}

private fun AgentViewportPane.toPaneKey(threadId: AgentViewportThreadId): AgentViewportPaneKey {
    return when (this) {
        is AgentViewportPane.Android -> AgentViewportPaneKey.Android(threadId, instanceId)
        is AgentViewportPane.Browser -> AgentViewportPaneKey.Browser(
            threadId = threadId,
            sessionId = sessionId.value,
        )
        is AgentViewportPane.DebugBrowser -> AgentViewportPaneKey.DebugBrowser(threadId)
        is AgentViewportPane.Wayland -> AgentViewportPaneKey.Wayland(displayId)
        is AgentViewportPane.Vnc -> AgentViewportPaneKey.Vnc(instanceId)
    }
}

internal fun WebViewPaneState.toAgentBrowserState(): AgentBrowserState {
    return AgentBrowserState(
        url = url,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        siteIcon = siteIcon,
        loadingState = when (loadingState) {
            WebViewPaneLoadingState.IDLE -> AgentBrowserLoadingState.IDLE
            WebViewPaneLoadingState.LOADING -> AgentBrowserLoadingState.LOADING
            WebViewPaneLoadingState.DISCONNECTED -> AgentBrowserLoadingState.DISCONNECTED
        },
    )
}

private fun createPane(
    pane: AgentViewportPane,
    androidDisplayBackend: com.ririv.infinity.virtualdisplay.AndroidDisplayBackend?,
    androidCanvasSize: Size,
    waylandTouchMode: WaylandTouchMode,
    context: android.content.Context,
): RetainedDisplayPane {
    return when (pane) {
        is AgentViewportPane.Android -> AndroidDisplayPane(
            context,
            requireNotNull(androidDisplayBackend) { "宿主未接入 Android 副屏特权后端" },
            androidCanvasSize,
        )
        is AgentViewportPane.Browser, is AgentViewportPane.DebugBrowser -> error("浏览器页面只能由独立宿主创建")
        is AgentViewportPane.Vnc -> error("VNC 副屏须由已批准的连接创建")
        is AgentViewportPane.Wayland -> {
            val content = WaylandDisplayPane(
                pane.displayId.toWaylandSessionId(),
                clipboardMode = WaylandClipboardMode.HOST_WINDOW_TEXT,
            ).apply { touchMode = waylandTouchMode }
            VirtualDisplayHostPane(content, onPreviewWindowFocusChanged = content::onPreviewWindowFocusChanged)
        }
    }
}
