package com.ririv.infinity.agentviewport

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.ririv.infinity.nativecomposer.NativeControlButton
import com.ririv.infinity.displaypane.DisplayPane
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val AgentViewportGripHitSize = 48.dp

private class GripMessage(val text: String, val durationMillis: Long)

private sealed interface DesktopLayer {
    data object Closed : DesktopLayer
    data object Tasks : DesktopLayer
    data class FullTitle(val task: AgentDockFeedback.TaskName) : DesktopLayer
}

@Composable
internal fun AgentDesktopControls(
    layout: AgentViewportLayout,
    previewSource: (AgentViewportTask) -> DisplayPane?,
    tasks: AgentViewportWindowTasks,
    safeFrame: IntRect,
    gripFrame: IntRect,
    headerPlacement: AgentViewportHeaderPlacement?,
    headerMenuOpen: Boolean,
    headerBubbleColors: AgentViewportHeaderBubbleColors,
    onOpenHeader: (() -> Unit)? = null,
    onDismissHeader: () -> Unit,
    actionAnchor: AgentWindowActionAnchor?,
    selectWindow: (AgentViewportThreadId, AgentViewportTaskId) -> Boolean,
    openInlineWindowActions: () -> Unit,
    restorePreview: (AgentViewportRestoreOrigin) -> Unit,
    onDragStart: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onWindowTip: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    showViewportGrip: Boolean = true,
    originInWindow: IntOffset = IntOffset.Zero,
) {
    var layer by remember(tasks.threadId, layout) { mutableStateOf<DesktopLayer>(DesktopLayer.Closed) }
    var gripMessage by remember(tasks.threadId) { mutableStateOf<GripMessage?>(null) }
    var lastPreviewedTask by remember(tasks.threadId) {
        mutableStateOf<AgentDockFeedback.TaskName?>(null)
    }
    var recent by remember(tasks.threadId) { mutableStateOf(emptyList<AgentViewportTaskId>()) }
    LaunchedEffect(tasks.focused, tasks.windows) {
        recent = recent.filter { id -> tasks.windows.any { it.id == id } }
        tasks.focused?.let { recent = recent.withRecentWindow(it) }
    }
    val slots = with(LocalDensity.current) {
        dockButtonCapacity(safeFrame.width, DockButtonSize.roundToPx(), DockItemGap.roundToPx(), DockSideInset.roundToPx())
    }
    if (actionAnchor == null) {
        if (headerPlacement != null) Box(modifier) {
            if (!headerMenuOpen && onOpenHeader != null) {
                val label = stringResource(R.string.agent_viewport_tasks)
                val frame = headerPlacement.frame
                val size = with(LocalDensity.current) { Modifier.size(frame.width.toDp(), frame.height.toDp()) }
                // 与 WebView 同级接收点按，不能让聊天的惯性滚动先吃掉这个按钮的点击。
                Box(Modifier.absoluteOffset { frame.topLeft }.then(size)
                    .semantics { contentDescription = label }
                    .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onOpenHeader))
            }
            var failed by remember(tasks.threadId, headerMenuOpen) { mutableStateOf(false) }
            var previewId by remember(tasks.threadId, headerMenuOpen) { mutableStateOf<AgentViewportTaskId?>(null) }
            var restoring by remember(tasks.threadId, headerMenuOpen) { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            val menuStillOpen by rememberUpdatedState(headerMenuOpen)
            val previewed = tasks.windows.firstOrNull { it.id == previewId }
                ?: tasks.windows.firstOrNull { it.id == tasks.focused }
            AgentTaskDock(
                tasks = tasks,
                slots = slots,
                headerDock = AgentHeaderDock(
                    safeFrame, headerPlacement, headerMenuOpen, onDismissHeader,
                    colors = headerBubbleColors,
                    selectedPreview = previewed?.id,
                    choosePreview = { if (!restoring) { previewId = it; failed = false } },
                ) { previewLimit ->
                    AgentMinimizedWindowPreview(
                        previewed?.let(previewSource), previewed?.id, previewLimit, failed,
                        enabled = previewed != null && !restoring,
                        noticeRes = previewed?.noticeRes,
                    ) { origin ->
                        val target = previewed ?: return@AgentMinimizedWindowPreview
                        if (restoring) return@AgentMinimizedWindowPreview
                        restoring = true
                        scope.launch {
                            try {
                                val selected = target.id == tasks.focused ||
                                    withContext(Dispatchers.IO) { selectWindow(tasks.threadId, target.id) }
                                if (menuStillOpen) {
                                    if (selected) restorePreview(origin)
                                    else failed = true
                                }
                            } finally {
                                restoring = false
                            }
                        }
                    }
                },
                recent = recent,
                selectWindow = selectWindow,
                onFeedback = {},
            ) { _, _ -> }
        }
        return
    }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val start by rememberUpdatedState(onDragStart)
    val move by rememberUpdatedState(onDragMove)
    val end by rememberUpdatedState(onDragEnd)
    val cancel by rememberUpdatedState(onDragCancel)
    val expanded = stringResource(R.string.agent_viewport_menu_expanded)
    val collapsed = stringResource(R.string.agent_viewport_menu_collapsed)
    val switchFailed = stringResource(R.string.agent_viewport_tasks_switch_failed)
    val textMeasurer = rememberTextMeasurer()
    val chromeFrame = agentWindowChromeFrame(safeFrame, actionAnchor)
    val density = LocalDensity.current
    val taskMenuOpen = layer == DesktopLayer.Tasks || layer is DesktopLayer.FullTitle
    val actionPlacement = with(density) {
        agentWindowActionPlacement(safeFrame, gripFrame, actionAnchor,
            WindowActionSize.roundToPx(), WindowActionInset.roundToPx(), GripFaceRise.roundToPx())
    }
    val compactWidth = with(density) {
        val gap = GripControlGap.roundToPx()
        val actionLeft = actionPlacement?.origin?.x ?: chromeFrame.right
        agentCompactGripWidth(chromeFrame, gripFrame, actionLeft, gap, GripTitleWidth.roundToPx())
    }

    fun nameIsTruncated(name: String): Boolean {
        val textWidth = compactWidth - with(density) { 2 * GripTitlePadding.roundToPx() }
        if (textWidth <= 0) return true
        val result = textMeasurer.measure(name, GripTitleStyle, TextOverflow.Ellipsis,
            maxLines = 1, constraints = Constraints(maxWidth = textWidth))
        return result.hasVisualOverflow || result.isLineEllipsized(0)
    }

    fun dismissLayer() {
        layer = if (layer is DesktopLayer.FullTitle) DesktopLayer.Tasks else DesktopLayer.Closed
    }

    BackHandler(enabled = taskMenuOpen, onBack = ::dismissLayer)

    fun openWindowActions() {
        gripMessage = null
        layer = DesktopLayer.Closed
        openInlineWindowActions()
    }

    LaunchedEffect(gripMessage) {
        val current = gripMessage ?: return@LaunchedEffect
        delay(current.durationMillis)
        gripMessage = null
    }
    LaunchedEffect(tasks.focused) {
        val current = layer as? DesktopLayer.FullTitle ?: return@LaunchedEffect
        if (current.task.id != tasks.focused) layer = DesktopLayer.Tasks
    }

    Box(modifier) {
        if (showViewportGrip) NativeControlButton(
            label = stringResource(R.string.agent_viewport_tasks),
            modifier = Modifier.absoluteOffset { gripFrame.topLeft }.size(AgentViewportGripHitSize)
                .onGloballyPositioned { coordinates = it }
                .semantics {
                    stateDescription = if (taskMenuOpen) expanded else collapsed
                }
                .pointerInput(tasks.threadId, layout) {
                    detectDragGestures(
                        onDragStart = { local ->
                            layer = DesktopLayer.Closed
                            gripMessage = null
                            coordinates?.takeIf { it.isAttached }?.let { start(it.localToRoot(local)) }
                        },
                        onDragEnd = { end() },
                        onDragCancel = { cancel() },
                    ) { event, _ ->
                        event.consume()
                        coordinates?.takeIf { it.isAttached }?.let { move(it.localToRoot(event.position)) }
                    }
                },
            onClick = { layer = if (taskMenuOpen) DesktopLayer.Closed else DesktopLayer.Tasks },
        ) {
            AgentViewportGripFace(gripMessage?.text, compactWidth)
        }
        if (taskMenuOpen) {
            AgentTaskDock(
                tasks = tasks,
                slots = slots,
                headerDock = null,
                recent = recent,
                selectWindow = selectWindow,
                onFeedback = {
                    when (it) {
                        is AgentDockFeedback.TaskName -> {
                            val opensFullName = tasks.focused == it.id &&
                                lastPreviewedTask == it && nameIsTruncated(it.name)
                            lastPreviewedTask = it
                            layer = if (opensFullName) DesktopLayer.FullTitle(it) else DesktopLayer.Tasks
                            gripMessage = if (opensFullName) null else GripMessage(it.name, 1000)
                        }
                        AgentDockFeedback.SwitchFailed -> {
                            lastPreviewedTask = null
                            layer = DesktopLayer.Tasks
                            gripMessage = GripMessage(switchFailed, 2400)
                        }
                    }
                },
            ) { focusedIndex, buttons ->
                AgentWindowTaskMenu(
                    safeFrame = safeFrame,
                    gripFrame = gripFrame,
                    actionAnchor = actionAnchor,
                    actionPlacement = actionPlacement,
                    expandedTitle = (layer as? DesktopLayer.FullTitle)?.task?.name,
                    onDismissRequest = ::dismissLayer,
                    openWindowActions = ::openWindowActions,
                    focusedIndex = focusedIndex,
                    onWindowTip = onWindowTip,
                    originInWindow = originInWindow,
                    taskDock = buttons,
                )
            }
        }
    }
}
