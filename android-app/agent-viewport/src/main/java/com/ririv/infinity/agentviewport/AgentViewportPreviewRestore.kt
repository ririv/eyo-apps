package com.ririv.infinity.agentviewport

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.zIndex

internal data class AgentViewportRestoreOrigin(val frameInWindow: IntRect, val bitmap: Bitmap?)

/** Carries the clicked thumbnail over the live window until the two frames meet. */
@Composable
internal fun AgentViewportRestoreThumbnail(
    bitmap: Bitmap,
    from: IntRect,
    to: IntRect,
    fitCanvas: Boolean,
    fraction: () -> Float,
) {
    val progress = fraction()
    val frame = viewportZoomFrame(from, to, progress)
    val corner = MinimizedPreviewCorner + (AgentBubbleCornerRadius - MinimizedPreviewCorner) * progress
    val shape = RoundedCornerShape(corner)
    val density = LocalDensity.current
    Image(
        bitmap.asImageBitmap(), contentDescription = null,
        modifier = Modifier.zIndex(2f).absoluteOffset { frame.topLeft }
            .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
            .graphicsLayer {
                this.shape = shape
                clip = true
                // 在窗体最后一段路程让出活画，避免重复显示两份内容。
                alpha = 1f - ((progress - .75f) / .25f).coerceIn(0f, 1f)
            }
            .background(AgentDockSurface)
            .border(Dp.Hairline, Color(0x58FFFFFF), shape),
        alignment = if (fitCanvas) Alignment.Center else Alignment.TopCenter,
        contentScale = if (fitCanvas) ContentScale.Fit else ContentScale.Crop,
    )
}
