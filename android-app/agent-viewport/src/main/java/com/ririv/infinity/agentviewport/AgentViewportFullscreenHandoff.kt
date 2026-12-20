package com.ririv.infinity.agentviewport

import android.graphics.Bitmap
import android.graphics.Rect
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex

internal sealed interface AgentViewportFullscreenHandoff {
    class Capturing : AgentViewportFullscreenHandoff
    data class Showing(val bitmap: Bitmap, val from: IntRect) : AgentViewportFullscreenHandoff
}

internal const val FullscreenHandoffFadeMillis = 120
private const val FullscreenHandoffRevealFraction = .82f

internal fun canRevealFullscreenFrame(progression: Float, measured: IntSize?, presented: IntSize?): Boolean =
    progression >= FullscreenHandoffRevealFraction && measured != null && presented == measured

internal fun fullscreenCaptureRect(frame: IntRect, rootInWindow: IntOffset): IntRect =
    frame.translate(rootInWindow)

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Copies the composed small window exactly as presented, including its existing crop and insets. */
internal fun captureFullscreenSource(
    context: Context,
    frame: IntRect,
    rootInWindow: IntOffset,
    callback: (Bitmap?) -> Unit,
) {
    val window = context.activity()?.window
    if (window == null || frame.width <= 0 || frame.height <= 0) {
        callback(null)
        return
    }
    val source = fullscreenCaptureRect(frame, rootInWindow)
    val bitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    try {
        // 取窗口已经合成的像素，不能再把原始内容纹理套一次缩放和留白。
        PixelCopy.request(window, Rect(source.left, source.top, source.right, source.bottom), bitmap, { result ->
            if (result == PixelCopy.SUCCESS) callback(bitmap)
            else { bitmap.recycle(); callback(null) }
        }, Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        bitmap.recycle()
        callback(null)
    }
}

/** Retains the outgoing frame until the newly sized live output can be revealed. */
@Composable
internal fun AgentViewportFullscreenCover(
    shot: AgentViewportFullscreenHandoff.Showing,
    to: IntRect,
    fraction: () -> Float,
    opacity: () -> Float,
    surface: Color,
    fitCanvas: Boolean,
) {
    val cover = if (fitCanvas) {
        val progress = fraction()
        val frame = viewportZoomFrame(shot.from, to, progress)
        val density = LocalDensity.current
        Modifier.absoluteOffset { frame.topLeft }
            .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
            .graphicsLayer { shape = RoundedCornerShape(AgentBubbleCornerRadius * (1f - progress)); clip = true }
            .background(surface)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
    } else {
        // 其他副屏已经捕获了合成后的窗口像素；浏览器则是原画布，二者不能用同一种裁切。
        Modifier.agentViewportZoomFrame(shot.from, shot.from, to, fraction, surface, anchor = ViewportZoomAnchor.TOP_RIGHT)
    }
    Box(Modifier.zIndex(1f).graphicsLayer { alpha = opacity() }.then(cover)) {
        Image(
            shot.bitmap.asImageBitmap(), contentDescription = null,
            modifier = Modifier.fillMaxSize(), alignment = if (fitCanvas) Alignment.Center else Alignment.TopStart,
            contentScale = if (fitCanvas) ContentScale.Fit else ContentScale.FillBounds,
        )
    }
}
