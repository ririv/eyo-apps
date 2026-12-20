package com.ririv.infinity.agentviewport

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import kotlinx.coroutines.delay

/** Draws the same task and window controls inside the Activity that owns the live browser. */
@Composable
fun AgentBrowserWindowControls(
    window: AgentBrowserWindowProjection,
    originInWindow: IntOffset,
    previewRootToScreen: (Offset) -> Offset,
    onMenuHitBounds: (IntRect, Boolean) -> Unit,
    onAction: (AgentBrowserWindowAction) -> Unit,
) {
    val origin = IntOffset(window.frame.left, window.frame.top)
    val frame = IntRect(0, 0, window.frame.width(), window.frame.height())
    val safe = IntRect(window.safeFrame.left, window.safeFrame.top, window.safeFrame.right, window.safeFrame.bottom).translate(-origin)
    val grip = IntRect(window.grip.left, window.grip.top, window.grip.right, window.grip.bottom).translate(-origin)
    val tasks = remember(window.threadId, window.tasks, window.focused) {
        window.tasks.associate { item ->
            val parts = item.key.split(':')
            val id = when (parts[0]) {
                "pane" -> AgentViewportTaskId.Pane(AgentViewportPaneKind.valueOf(parts[1]))
                "android" -> AgentViewportTaskId.AndroidTask(com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId(parts[1].toInt(), parts[2].toInt()))
                "wayland" -> AgentViewportTaskId.LinuxWindow(AgentDisplayWindowId.Wayland(parts[1].toLong()))
                "x11" -> AgentViewportTaskId.LinuxWindow(AgentDisplayWindowId.X11(parts[1].toLong()))
                else -> error("未知副屏任务类型：${item.key}")
            }
            item.key to AgentViewportTask(id, AgentViewportPaneKind.valueOf(item.kind), item.title, item.icon)
        }.let { byKey -> AgentViewportWindowTasks(window.threadId, byKey.values.toList(), byKey[window.focused]?.id) }
    }
    val originPx = Offset(origin.x.toFloat(), origin.y.toFloat())
    val context = LocalContext.current
    val menu = remember(window.threadId, window.layout, window.previewOnly) { InlineViewportWindowMenu() }
    val close = AgentWindowCloseControl(R.string.agent_viewport_close) { onAction(AgentBrowserWindowAction.Close) }
    val resize = if (window.layout == AgentViewportLayout.WINDOWED) {
        agentWindowResizeSemantics { onAction(AgentBrowserWindowAction.ResizeStep(it)) }
    } else Modifier
    var lastCorner by remember(window.threadId) { mutableStateOf<AgentWindowCorner?>(null) }
    val cornerAlpha = remember(window.threadId) { Animatable(0f) }
    val resizeCorner = (window.gesture as? AgentBrowserWindowGesture.Resizing)?.corner
    LaunchedEffect(resizeCorner) {
        if (resizeCorner != null) {
            lastCorner = resizeCorner
            cornerAlpha.snapTo(1f)
        } else if (lastCorner != null) {
            delay(ResizeFeedbackMillis)
            cornerAlpha.animateTo(0f, tween(ResizeFadeMillis))
            lastCorner = null
        }
    }
    BackHandler(enabled = menu.isActive, onBack = menu::dismiss)
    Box(Modifier.fillMaxSize().then(resize).dismissInlineViewportWindowMenu(menu)) {
        if (window.previewOnly) {
            SideEffect { onMenuHitBounds(IntRect.Zero, false) }
            Box(Modifier.matchParentSize().viewportPreviewGestures(
                threadId = window.threadId,
                onExpand = { onAction(AgentBrowserWindowAction.ExpandPreview) },
                onDragStart = { onAction(AgentBrowserWindowAction.DragStart(it)) },
                onDragMove = { onAction(AgentBrowserWindowAction.DragMove(it)) },
                onDragEnd = { onAction(AgentBrowserWindowAction.DragEnd) },
                onDragCancel = { onAction(AgentBrowserWindowAction.CancelDrag) },
                rootToWorkspace = previewRootToScreen,
            ))
        } else {
            AgentDesktopControls(
                layout = window.layout, previewSource = { null }, tasks = tasks, safeFrame = safe, gripFrame = grip,
                headerPlacement = null, headerMenuOpen = false,
                headerBubbleColors = AgentViewportHeaderBubbleColors(Color.Transparent, Color.Transparent), onDismissHeader = {},
                actionAnchor = if (window.layout == AgentViewportLayout.FULLSCREEN) AgentWindowActionAnchor.Fullscreen
                    else AgentWindowActionAnchor.Windowed(frame),
                selectWindow = { _, id -> onAction(AgentBrowserWindowAction.SelectTask(id.browserWireKey())); true },
                restorePreview = {},
                onDragStart = { onAction(AgentBrowserWindowAction.DragStart(it + originPx)) },
                onDragMove = { onAction(AgentBrowserWindowAction.DragMove(it + originPx)) },
                onDragEnd = { onAction(AgentBrowserWindowAction.DragEnd) },
                onDragCancel = { onAction(AgentBrowserWindowAction.CancelDrag) },
                onWindowTip = { onAction(AgentBrowserWindowAction.Tip(it?.plus(origin.x))) },
                modifier = Modifier.fillMaxSize(),
                openInlineWindowActions = menu::open,
                showViewportGrip = !menu.isActive,
                originInWindow = originInWindow,
            )
            InlineViewportWindowActions(
                menu, window.layout, frame, safe, grip,
                captureBackdrop = { callback -> captureFullscreenSource(context, frame, origin, callback) },
                prepareHandoff = { null }, resize = { onAction(AgentBrowserWindowAction.Layout(it)) },
                close = close, frameTrace = null, snapshotKey = window.threadId, onHitBounds = onMenuHitBounds,
            )
        }
        if (window.layout == AgentViewportLayout.WINDOWED) {
            val access = if (window.previewOnly) AgentWindowAccess.PREVIEW_ONLY else AgentWindowAccess.INTERACTIVE
            AgentWindowResizeOverlay(frame, access, resizeCorner ?: lastCorner) {
                if (resizeCorner != null) 1f else cornerAlpha.value
            }
        }
    }
}
