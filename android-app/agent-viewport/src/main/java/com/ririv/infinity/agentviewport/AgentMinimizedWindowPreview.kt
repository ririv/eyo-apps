package com.ririv.infinity.agentviewport

import android.graphics.Bitmap
import android.util.Size
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.displaypane.DisplayPane
import com.ririv.infinity.displaypane.DisplayPaneFrame
import kotlin.math.roundToInt

internal val MinimizedPreviewWidthLimit = 176.dp
internal val MinimizedPreviewHeightLimit = 256.dp
internal val MinimizedPreviewCorner = 15.dp
private const val PreviewTransitionMillis = 140

private sealed interface WindowPreviewFrame {
    val frameSize: IntSize?

    data class Ready(val bitmap: Bitmap, override val frameSize: IntSize) : WindowPreviewFrame
    data class Unavailable(override val frameSize: IntSize?) : WindowPreviewFrame
}

private class PreviewCapture

private data class CapturedPreview(val capture: PreviewCapture, val frame: WindowPreviewFrame)

/** 读取保留的画面，不挂载原生 View，也不把输入发给任务。 */
@Composable
internal fun AgentMinimizedWindowPreview(
    pane: DisplayPane?,
    taskId: AgentViewportTaskId?,
    limit: IntSize,
    failed: Boolean,
    enabled: Boolean,
    noticeRes: Int? = null,
    onExpand: (AgentViewportRestoreOrigin) -> Unit,
) {
    val density = LocalDensity.current
    val capture = remember(pane, taskId, limit) { PreviewCapture() }
    var displayed by remember { mutableStateOf<CapturedPreview?>(null) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(capture) {
        var active = true
        fun publish(output: DisplayPaneFrame?) {
            if (!active) {
                output?.bitmap?.recycle()
            } else {
                val frame = if (output == null) WindowPreviewFrame.Unavailable(displayed?.frame?.frameSize)
                else {
                    // 保留原始尺寸，让边框比例不受缩略图取整影响。
                    val size = IntSize(output.sourceSize.width, output.sourceSize.height)
                    WindowPreviewFrame.Ready(output.bitmap, size)
                }
                displayed = CapturedPreview(capture, frame)
            }
        }
        if (pane == null || limit.width <= 0 || limit.height <= 0) publish(null)
        else pane.capturePreview(Size(limit.width, limit.height), ::publish)
        onDispose { active = false }
    }

    val transition = updateTransition(displayed, label = "viewport-preview")
    val visible = displayed ?: return
    val targetSize = visible.frame.frameSize?.let { fitAgentPreview(it, limit) }
        ?: IntSize(limit.width, minOf(limit.height, with(density) { 48.dp.roundToPx() }))
    val previewSize by animateIntSizeAsState(targetSize, tween(PreviewTransitionMillis), label = "viewport-preview-size")
    // 快速切回同一任务也必须等待这次截图，不能用上一请求的缩略图触发恢复。
    val canExpand = enabled && coordinates != null && visible.capture === capture &&
        transition.currentState === visible && previewSize == targetSize
    val description = stringResource(when {
        failed -> R.string.agent_viewport_tasks_switch_failed
        noticeRes != null -> noticeRes
        visible.capture === capture && visible.frame is WindowPreviewFrame.Unavailable ->
            R.string.agent_viewport_preview_unavailable
        else -> R.string.agent_viewport_preview_image
    })
    val shape = RoundedCornerShape(MinimizedPreviewCorner)
    Box(
        with(density) { Modifier.size(previewSize.width.toDp(), previewSize.height.toDp()) }
            .onGloballyPositioned { coordinates = it }
            .clip(shape).background(AgentDockSurface)
            .border(Dp.Hairline, Color(0x58FFFFFF), shape)
            .semantics { contentDescription = description }
            .clickable(interactionSource = null, indication = null, enabled = canExpand, role = Role.Button,
                onClickLabel = stringResource(R.string.agent_viewport_enter_window)) {
                val rect = coordinates?.takeIf { it.isAttached }?.boundsInWindow() ?: return@clickable
                val frame = IntRect(rect.left.roundToInt(), rect.top.roundToInt(), rect.right.roundToInt(), rect.bottom.roundToInt())
                if (frame.width > 0 && frame.height > 0) {
                    val bitmap = if (failed) null else (visible.frame as? WindowPreviewFrame.Ready)?.bitmap
                    onExpand(AgentViewportRestoreOrigin(frame, bitmap))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (failed) PreviewMessage(R.string.agent_viewport_tasks_switch_failed)
        else if (noticeRes != null) PreviewMessage(noticeRes)
        else transition.AnimatedContent(
            modifier = Modifier.matchParentSize().clearAndSetSemantics {},
            transitionSpec = {
                // 新图淡入时让上一张保持不透明，避免两层同时变淡而露出底色。
                (fadeIn(tween(PreviewTransitionMillis)) togetherWith ExitTransition.KeepUntilTransitionsFinished).using(null)
            },
        ) { snapshot ->
            Box(Modifier.fillMaxSize().background(AgentDockSurface), contentAlignment = Alignment.Center) {
                when (val frame = snapshot?.frame) {
                    is WindowPreviewFrame.Ready -> Image(
                        frame.bitmap.asImageBitmap(), contentDescription = null,
                        modifier = Modifier.matchParentSize(), contentScale = ContentScale.Fit,
                    )
                    is WindowPreviewFrame.Unavailable -> PreviewMessage(R.string.agent_viewport_preview_unavailable)
                    null -> Unit
                }
            }
        }
    }
}

@Composable
private fun PreviewMessage(resource: Int) {
    BasicText(stringResource(resource), style = TextStyle(AgentDockForeground, fontSize = 12.sp))
}
