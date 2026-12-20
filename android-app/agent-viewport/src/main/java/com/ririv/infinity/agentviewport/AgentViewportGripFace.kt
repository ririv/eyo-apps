package com.ririv.infinity.agentviewport

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.NativeIcon

internal val GripTitlePadding = 6.dp
internal val GripTitleWidth = 220.dp
internal val GripFaceRise = 5.dp
internal val GripDotFaceSize = 22.dp
internal val DragGhostWidth = 32.dp
internal val DragGhostHeight = 20.dp
internal val GripTitleStyle = TextStyle(color = AgentDockForeground, fontSize = 13.sp, fontWeight = FontWeight.Medium)

internal fun gripFaceLeft(center: Int, labelWidth: Int, left: Int, right: Int): Int =
    (center - labelWidth / 2).coerceIn(left, maxOf(left, right - labelWidth))

/** 文案只替换把柄的外观，不参与把柄、任务栏和窗口的尺寸计算。 */
@Composable
internal fun AgentViewportGripFace(message: String?, maxWidth: Int) {
    if (message == null || maxWidth == 0) {
        AgentViewportGripDots(Modifier.offset(y = -GripFaceRise))
        return
    }

    Layout(
        modifier = Modifier.fillMaxSize().offset(y = -GripFaceRise),
        content = {
            Box(
                Modifier.heightIn(min = 20.dp).background(AgentDockSurface, CircleShape)
                    .padding(horizontal = GripTitlePadding)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(message, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = GripTitleStyle)
            }
        },
    ) { nodes, constraints ->
        val face = nodes.single().measure(Constraints(
            maxWidth = maxWidth, maxHeight = constraints.maxHeight,
        ))
        layout(constraints.maxWidth, constraints.maxHeight) {
            face.place((constraints.maxWidth - face.width) / 2, (constraints.maxHeight - face.height) / 2)
        }
    }
}

@Composable
internal fun AgentViewportGripDots(modifier: Modifier = Modifier, opacity: Float = 1f) {
    Box(modifier.size(GripDotFaceSize), contentAlignment = Alignment.Center) {
        NativeIcon("ellipsis", Color.Black.copy(alpha = .7f * opacity), Modifier.size(20.dp).offset(y = 1.dp))
        NativeIcon("ellipsis", AgentDockForeground.copy(alpha = opacity), Modifier.size(20.dp))
    }
}

@Composable
internal fun AgentViewportDragGhost(modifier: Modifier = Modifier) {
    Box(
        modifier.size(DragGhostWidth, DragGhostHeight)
            .background(Color(0xBA171A20), CircleShape)
            .border(Dp.Hairline, Color(0x59FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        AgentViewportGripDots(opacity = .9f)
    }
}

@Composable
internal fun AgentExpandedGripTitle(title: String, onClose: () -> Unit) {
    Box(
        Modifier.background(AgentDockSurface, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = stringResource(R.string.agent_viewport_task_title_close), onClick = onClose)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(title, style = GripTitleStyle.copy(textAlign = TextAlign.Center))
    }
}
