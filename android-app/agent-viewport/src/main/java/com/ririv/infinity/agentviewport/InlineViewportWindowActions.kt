package com.ririv.infinity.agentviewport

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal class InlineViewportWindowMenu {
    sealed interface Phase {
        data object Closed : Phase
        data object Preparing : Phase
        data class Open(val handoff: (() -> Unit)?) : Phase
        data class Closing(val handoff: (() -> Unit)?) : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Closed)
        private set
    var hitBounds: IntRect? = null
    val isActive get() = phase != Phase.Closed

    fun open() {
        if (phase == Phase.Closed) phase = Phase.Preparing
    }

    fun show(handoff: (() -> Unit)?) {
        if (phase == Phase.Preparing) phase = Phase.Open(handoff)
    }

    fun dismiss() {
        phase = when (val current = phase) {
            is Phase.Open -> Phase.Closing(current.handoff)
            is Phase.Closing -> current
            else -> Phase.Closed
        }
    }

    fun clear() {
        phase = Phase.Closed
        hitBounds = null
    }
}

internal fun Modifier.dismissInlineViewportWindowMenu(menu: InlineViewportWindowMenu) = pointerInput(menu) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val point = IntOffset(down.position.x.roundToInt(), down.position.y.roundToInt())
        if (menu.isActive && menu.hitBounds?.contains(point) == false) {
            menu.dismiss()
            down.consume()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

internal fun Density.containedViewportWindowActions(shell: IntRect, systemSafe: IntRect, grip: IntRect): AgentWindowActionPlacement? {
    // 在小窗局部坐标中与系统安全区求交，绘制和点击共用该范围。
    val local = IntRect(IntOffset.Zero, shell.size)
    val safe = systemSafe.translate(-shell.topLeft).intersect(local)
    if (safe.width <= 0 || safe.height <= 0) return null
    return agentWindowActionPlacement(safe, grip.translate(-shell.topLeft), AgentWindowActionAnchor.Windowed(local),
        WindowActionSize.roundToPx(), WindowActionInset.roundToPx(), GripFaceRise.roundToPx())
}

/** Renders the title-bar menu and handles input within the same clipped viewport shell. */
@Composable
internal fun InlineViewportWindowActions(
    menu: InlineViewportWindowMenu,
    layout: AgentViewportLayout,
    shell: IntRect,
    systemSafe: IntRect,
    grip: IntRect,
    captureBackdrop: ((callback: (Bitmap?) -> Unit) -> Unit)?,
    prepareHandoff: suspend () -> (() -> Unit)?,
    resize: (AgentViewportLayout) -> Unit,
    close: AgentWindowCloseControl?,
    frameTrace: AgentViewportFrameTrace?,
    snapshotKey: Any?,
    onHitBounds: (IntRect, Boolean) -> Unit = { _, _ -> },
) {
    val density = LocalDensity.current
    val phase = menu.phase
    val expanded = phase is InlineViewportWindowMenu.Phase.Open
    val handoff = when (phase) {
        is InlineViewportWindowMenu.Phase.Open -> phase.handoff
        is InlineViewportWindowMenu.Phase.Closing -> phase.handoff
        else -> null
    }
    val placement = density.containedViewportWindowActions(shell, systemSafe, grip) ?: return
    val geometry = with(density) {
        windowActionGeometry(placement, if (handoff == null) WindowActionRow.STANDARD else WindowActionRow.WITH_PRIMARY_HANDOFF)
    }
    val progress = rememberWindowActionProgress(layout, expanded)
    val closingComplete = phase is InlineViewportWindowMenu.Phase.Closing && progress == 0f
    LaunchedEffect(phase == InlineViewportWindowMenu.Phase.Preparing) {
        if (phase == InlineViewportWindowMenu.Phase.Preparing) menu.show(prepareHandoff())
    }
    LaunchedEffect(closingComplete) { if (closingComplete) menu.clear() }
    SideEffect {
        val bounds = geometry.hitFrame.translate(shell.topLeft)
        menu.hitBounds = bounds
        // 未展开时只有右上角的单个按钮可点击，不能把未来展开的整排区域从网页夺走。
        val trigger = with(density) { WindowActionSize.roundToPx().let { IntSize(it, it) } }
        val activeTouchBounds = if (phase == InlineViewportWindowMenu.Phase.Closed)
            IntRect(placement.origin, trigger).translate(shell.topLeft) else bounds
        onHitBounds(activeTouchBounds, menu.isActive)
        frameTrace?.glass = "inline=${with(density) { windowActionGlassFrame(geometry, progress) }.translate(shell.topLeft).traceEdges()}"
    }

    // 一次菜单开合只采一帧副屏内容，作为窗内的模糊底图。
    val wantsBackdrop = phase != InlineViewportWindowMenu.Phase.Closed
    var backdrop by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(snapshotKey, wantsBackdrop) {
        backdrop = if (captureBackdrop != null && wantsBackdrop) suspendCancellableCoroutine { waiting ->
            captureBackdrop { bitmap ->
                if (waiting.isActive) waiting.resume(bitmap) else bitmap?.recycle()
            }
        } else null
    }
    val face = with(density) { windowActionGlassFrame(geometry, progress) }
    val drawable = remember(density.density) { FrostedCapsuleDrawable(density.density) }
    Box(Modifier.absoluteOffset { face.topLeft }
        .size(with(density) { face.width.toDp() }, with(density) { face.height.toDp() })
        .clip(CircleShape)) {
        backdrop?.takeUnless { it.isRecycled }?.let { bitmap ->
            Canvas(Modifier.matchParentSize().blur(10.dp)) {
                fun sx(x: Int) = (x * bitmap.width.toLong() / shell.width).toInt()
                fun sy(y: Int) = (y * bitmap.height.toLong() / shell.height).toInt()
                drawIntoCanvas {
                    it.nativeCanvas.drawBitmap(bitmap, Rect(sx(face.left), sy(face.top), sx(face.right), sy(face.bottom)),
                        Rect(0, 0, face.width, face.height), null)
                }
            }
        }
        Canvas(Modifier.matchParentSize()) {
            drawable.layout = layout
            drawable.geometry = geometry
            drawable.setBounds(0, 0, face.width, face.height)
            drawIntoCanvas { drawable.draw(it.nativeCanvas) }
        }
    }
    if (phase == InlineViewportWindowMenu.Phase.Closed || phase == InlineViewportWindowMenu.Phase.Preparing) {
        Box(Modifier.absoluteOffset { placement.origin }) {
            AgentWindowActionTrigger(enabled = phase == InlineViewportWindowMenu.Phase.Closed, onClick = menu::open)
        }
    } else {
        AgentWindowActionButtons(
            layout, expanded && progress >= .9f, close?.copy(perform = { menu.clear(); close.perform() }),
            handoff?.let { action -> { menu.clear(); action() } },
            changeLayout = { target ->
                frameTrace?.record("action", "resize inline from=$layout to=$target")
                // 先收起窗内菜单，再切换外框布局。
                menu.clear()
                resize(target)
            },
            modifier = Modifier.absoluteOffset { geometry.hitFrame.topLeft }
                .size(with(density) { geometry.hitFrame.width.toDp() }, WindowActionSize),
        )
    }
}
