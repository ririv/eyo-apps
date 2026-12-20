package com.ririv.infinity.agentviewport

import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.annotation.DrawableRes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun AgentViewportPaneIcon(kind: AgentViewportPaneKind, icon: android.graphics.Bitmap?, tint: Color, size: Dp = 16.dp) {
    when (kind) {
        AgentViewportPaneKind.BROWSER, AgentViewportPaneKind.DEBUG_BROWSER -> BrowserPaneIcon(icon, tint, size)
        AgentViewportPaneKind.ANDROID -> if (icon != null) PaneBitmapIcon(icon, size)
            else ViewportTypeIcon(R.drawable.viewport_android, tint, size)
        AgentViewportPaneKind.WAYLAND, AgentViewportPaneKind.VNC -> ViewportTypeIcon(R.drawable.viewport_wayland, tint, size)
    }
}

@Composable
private fun BrowserPaneIcon(siteIcon: android.graphics.Bitmap?, tint: Color, size: Dp) {
    if (siteIcon != null) {
        PaneBitmapIcon(siteIcon, size)
        return
    }
    Canvas(Modifier.size(size)) {
        val unit = this.size.width / 32f
        val stroke = Stroke(1.8f * unit)
        drawCircle(tint, radius = 13f * unit, style = stroke)
        drawOval(tint, topLeft = Offset(10f * unit, 3f * unit), size = Size(12f * unit, 26f * unit), style = stroke)
        drawLine(tint, Offset(3f * unit, 16f * unit), Offset(29f * unit, 16f * unit), stroke.width)
        drawLine(tint, Offset(6f * unit, 9f * unit), Offset(26f * unit, 9f * unit), stroke.width)
        drawLine(tint, Offset(6f * unit, 23f * unit), Offset(26f * unit, 23f * unit), stroke.width)
    }
}

@Composable
private fun PaneBitmapIcon(icon: android.graphics.Bitmap, size: Dp) {
    Image(bitmap = icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size), contentScale = ContentScale.Fit)
}

@Composable
private fun ViewportTypeIcon(@DrawableRes drawable: Int, tint: Color, size: Dp) {
    Image(
        painter = painterResource(drawable),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = Modifier.size(size),
    )
}
