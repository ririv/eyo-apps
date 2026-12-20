package com.ririv.infinity.floatingchat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ririv.infinity.nativecomposer.ComposerPalette
import kotlinx.coroutines.delay

@Composable
internal fun FloatingConversationIndicator(status: FloatingRowStatus, colors: ComposerPalette, pending: Color) {
    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
        when (status) {
            FloatingRowStatus.NONE -> Unit
            FloatingRowStatus.PENDING -> Canvas(Modifier.size(6.dp)) { drawCircle(pending) }
            FloatingRowStatus.UNREAD -> Canvas(Modifier.size(6.dp)) {
                drawCircle(if (colors.glass.luminance() < .5f) Color(0xFF60A5FA) else Color(0xFF3B82F6))
            }
            FloatingRowStatus.RUNNING -> RunningConversationDots(colors.secondary)
        }
    }
}

@Composable
private fun RunningConversationDots(color: Color) {
    val context = LocalContext.current
    val motionScale = remember(context) {
        android.provider.Settings.Global.getFloat(
            context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        )
    }
    var phase by remember { mutableIntStateOf(0) }
    LaunchedEffect(motionScale) {
        if (motionScale <= 0f) return@LaunchedEffect
        while (true) {
            delay((220 * motionScale).toLong().coerceAtLeast(1))
            phase = (phase + 1) % 9
        }
    }
    Box(Modifier.size(16.dp)) {
        repeat(9) { index ->
            val offset = (index - phase + 9) % 9
            val alpha = animateFloatAsState(
                if (offset == 0 || offset == 4 || offset == 5) .9f else .15f,
                tween(300), label = "会话运行圆点",
            )
            Canvas(Modifier.matchParentSize()) {
                drawCircle(
                    color, radius = 1.75.dp.toPx(), alpha = alpha.value,
                    center = Offset((2 + index % 3 * 6).dp.toPx(), (2 + index / 3 * 6).dp.toPx()),
                )
            }
        }
    }
}
