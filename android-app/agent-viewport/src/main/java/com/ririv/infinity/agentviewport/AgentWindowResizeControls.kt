package com.ririv.infinity.agentviewport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

private val ResizeHitSize = 40.dp
private val ResizeOuterHitSize = 12.dp
internal const val ResizeFeedbackMillis = 650L
internal const val ResizeFadeMillis = 180
private const val PreviewHintMillis = 2_000L

@Composable
internal fun Modifier.viewportPreviewGestures(
    threadId: AgentViewportThreadId,
    onExpand: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    rootToWorkspace: (Offset) -> Offset = { it },
): Modifier {
    var coordinates by remember(threadId) { mutableStateOf<LayoutCoordinates?>(null) }
    val map by rememberUpdatedState(rootToWorkspace)
    val start by rememberUpdatedState(onDragStart)
    val move by rememberUpdatedState(onDragMove)
    val end by rememberUpdatedState(onDragEnd)
    val cancel by rememberUpdatedState(onDragCancel)
    return onGloballyPositioned { coordinates = it }
        .pointerInput(threadId) {
            // 用工作区坐标而非小窗坐标，避免窗跟随手指移动后，下一帧把窗口自己的位移也算进来。
            fun point(local: Offset): Offset? =
                coordinates?.takeIf { it.isAttached }?.let { map(it.localToRoot(local)) }
            detectDragGestures(
                orientationLock = null,
                onDragStart = { down, _, _ -> point(down.position)?.let(start) },
                onDrag = { change, _ -> point(change.position)?.let(move) },
                onDragEnd = { up -> point(up.position)?.let(move); end() },
                onDragCancel = { cancel() },
            )
        }
        .clickable(interactionSource = null, indication = null,
            onClickLabel = stringResource(R.string.agent_viewport_expand_preview), role = Role.Button, onClick = onExpand)
}

fun browserWindowResizeCorner(width: Int, height: Int, x: Float, y: Float, density: Float): AgentWindowCorner? {
    val size = androidx.compose.ui.unit.IntSize(width, height)
    val hit = (ResizeHitSize.value * density).toInt()
    return AgentWindowCorner.entries.firstOrNull { it.hitRect(size, hit, 0).containsPoint(Offset(x, y)) }
}

@Composable
internal fun agentWindowResizeSemantics(onStep: (Int) -> Unit): Modifier {
    val larger = stringResource(R.string.agent_viewport_resize_larger)
    val smaller = stringResource(R.string.agent_viewport_resize_smaller)
    return Modifier.semantics {
        customActions = listOf(
            CustomAccessibilityAction(larger) { onStep(1); true },
            CustomAccessibilityAction(smaller) { onStep(-1); true },
        )
    }
}

@Composable
internal fun agentWindowResizeInput(
    threadId: AgentViewportThreadId?,
    frame: IntRect?,
    onStart: (AgentWindowCorner, Offset) -> Boolean,
    onMove: (Offset) -> Unit,
    onFinish: (Boolean) -> Unit,
    onStep: (Int) -> Unit,
): Modifier {
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val finish by rememberUpdatedState(onFinish)
    val resizeFrame by rememberUpdatedState(frame)
    var coordinates by remember(threadId) { mutableStateOf<LayoutCoordinates?>(null) }
    if (threadId == null || frame == null) return Modifier
    return Modifier
        .onGloballyPositioned { coordinates = it }
        .then(agentWindowResizeSemantics(onStep))
        .pointerInput(threadId) {
            val hit = ResizeHitSize.roundToPx()
            val outer = ResizeOuterHitSize.roundToPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val frameAtDown = resizeFrame ?: return@awaitEachGesture
                val inWindow = down.position - Offset(frameAtDown.left.toFloat(), frameAtDown.top.toFloat())
                val fromOutside = !frameAtDown.containsPoint(down.position)
                val corner = AgentWindowCorner.entries.firstOrNull {
                    it.hitRect(frameAtDown.size, hit, outer).containsPoint(inWindow)
                } ?: return@awaitEachGesture
                val root = coordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
                val origin = root.localToRoot(down.position)
                var dragging = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (event.changes.any { it.id != down.id && it.pressed }) break
                        if (!change.pressed) {
                            if (dragging && change.previousPressed) {
                                val confirmed = !change.isConsumed
                                change.consume()
                                dragging = false
                                finish(confirmed)
                            }
                            break
                        }
                        val point = root.localToRoot(change.position)
                        val delta = point - origin
                        // 只有越过拖动阈值才接管事件；点一下仍是副屏内容自己的点击。
                        if (!dragging && delta.getDistance() >= viewConfiguration.touchSlop) {
                            // 从窗外起手只认斜拖，纵向滚动和横向手势仍留给聊天。
                            if (fromOutside && !corner.acceptsOuterDrag(delta)) break
                            if (!start(corner, origin)) break
                            dragging = true
                        }
                        if (dragging) {
                            change.consume()
                            move(point)
                        }
                    }
                } finally {
                    if (dragging) finish(false)
                }
            }
        }
}

@Composable
internal fun AgentWindowResizeOverlay(
    frame: IntRect,
    access: AgentWindowAccess,
    activeCorner: AgentWindowCorner?,
    hintAlpha: () -> Float,
) {
    if (frame.width <= 0 || frame.height <= 0) return
    val density = LocalDensity.current
    val overlay = Modifier.zIndex(2f).absoluteOffset { frame.topLeft }.size(
        with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() },
    )
    if (access == AgentWindowAccess.PREVIEW_ONLY) {
        var hintVisible by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            delay(PreviewHintMillis)
            hintVisible = false
        }
        Box(overlay.padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
            AnimatedVisibility(visible = hintVisible, exit = fadeOut(tween(ResizeFadeMillis))) {
                BasicText(
                    stringResource(R.string.agent_viewport_preview_only),
                    Modifier.background(Color(0xAB000000), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                    style = TextStyle(color = Color.White, fontSize = 11.sp),
                    maxLines = 1,
                )
            }
        }
    }
    if (activeCorner != null) Canvas(overlay) {
        scale(scaleX = activeCorner.xSign.toFloat(), scaleY = activeCorner.ySign.toFloat()) {
            val edge = 1.dp.toPx()
            val right = size.width - edge
            val bottom = size.height - edge
            val leg = 17.dp.toPx()
            val radius = AgentBubbleCornerRadius.toPx() - edge
            val corner = Path().apply {
                moveTo(right, bottom - leg)
                lineTo(right, bottom - radius)
                quadraticTo(right, bottom, right - radius, bottom)
                lineTo(right - leg, bottom)
            }
            val alpha = hintAlpha()
            drawPath(corner, Color.Black, alpha = .53f * alpha, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            drawPath(corner, Color.White, alpha = .91f * alpha, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}
