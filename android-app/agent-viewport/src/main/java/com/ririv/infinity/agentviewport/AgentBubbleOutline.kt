package com.ririv.infinity.agentviewport

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

val AgentBubbleBorderColor = Color(0x35FFFFFF)
val AgentBubbleBorderWidth = .8.dp
val AgentBubbleCornerRadius = 10.dp

internal fun agentBubbleGlass(top: Float, bottom: Float): Brush =
    Brush.verticalGradient(listOf(Color(0xFF50535E), Color(0xFF393B45)), startY = top, endY = bottom)

internal enum class AgentBubbleEdge { TOP, BOTTOM }

internal data class AgentBubbleTip(val edge: AgentBubbleEdge, val center: Float, val halfWidth: Float, val depth: Float)

/** Draws the reference bubble outline as one path, including its pointer. */
internal fun agentBubblePath(
    body: Rect,
    cornerWidth: Float,
    topCornerHeight: Float,
    bottomCornerHeight: Float = topCornerHeight,
    tip: AgentBubbleTip? = null,
): Path {
    val rx = minOf(cornerWidth, body.width / 2)
    val ryTop = minOf(topCornerHeight, body.height / 2)
    val ryBottom = minOf(bottomCornerHeight, body.height / 2)
    val leftCurve = body.left + rx
    val rightCurve = body.right - rx
    return Path().apply {
        fun horizontalEdge(edge: AgentBubbleEdge) {
            val top = edge == AgentBubbleEdge.TOP
            val y = if (top) body.top else body.bottom
            if (tip != null && tip.edge == edge && rightCurve > leftCurve) {
                val half = minOf(tip.halfWidth, (rightCurve - leftCurve) / 2)
                val center = tip.center.coerceIn(leftCurve + half, rightCurve - half)
                val direction = if (top) 1 else -1
                fun x(ratio: Float) = center + ratio * half * direction
                fun rise(ratio: Float) = y - ratio * tip.depth * direction
                lineTo(x(-1f), y)
                cubicTo(x(-.6f), y, x(-.4f), rise(.375f), x(-.2f), rise(.75f))
                quadraticTo(center, rise(1.125f), x(.2f), rise(.75f))
                cubicTo(x(.4f), rise(.375f), x(.6f), y, x(1f), y)
            }
            lineTo(if (top) rightCurve else leftCurve, y)
        }
        moveTo(leftCurve, body.top)
        horizontalEdge(AgentBubbleEdge.TOP)
        quadraticTo(body.right, body.top, body.right, body.top + ryTop)
        lineTo(body.right, body.bottom - ryBottom)
        quadraticTo(body.right, body.bottom, rightCurve, body.bottom)
        horizontalEdge(AgentBubbleEdge.BOTTOM)
        quadraticTo(body.left, body.bottom, body.left, body.bottom - ryBottom)
        lineTo(body.left, body.top + ryTop)
        quadraticTo(body.left, body.top, leftCurve, body.top)
        close()
    }
}

internal fun Modifier.agentViewportBubbleFrame(tipCenterPx: Float?): Modifier =
    drawWithCache {
        val stroke = AgentBubbleBorderWidth.toPx()
        val inset = stroke / 2
        val body = Rect(inset, inset, maxOf(inset, size.width - inset), maxOf(inset, size.height - inset))
        val radius = AgentBubbleCornerRadius.toPx()
        val tip = tipCenterPx?.let { AgentBubbleTip(AgentBubbleEdge.TOP, it, 10.dp.toPx(), 8.dp.toPx()) }
        val outline = agentBubblePath(body, radius, radius, tip = tip)
        val glass = agentBubbleGlass(body.top - (tip?.depth ?: 0f), body.bottom)
        onDrawWithContent {
            drawPath(outline, glass)
            drawContent()
            drawPath(outline, AgentBubbleBorderColor, style = Stroke(stroke, join = StrokeJoin.Round))
        }
    }.clip(RoundedCornerShape(AgentBubbleCornerRadius))

/** Draws the dock pointer without painting a second window behind the live browser. */
internal fun Modifier.agentViewportBubbleTip(tipCenterPx: Float): Modifier = drawWithCache {
    val stroke = AgentBubbleBorderWidth.toPx()
    val radius = AgentBubbleCornerRadius.toPx()
    val tip = AgentBubbleTip(AgentBubbleEdge.TOP, tipCenterPx, 10.dp.toPx(), 8.dp.toPx())
    val outline = agentBubblePath(Rect(0f, 0f, size.width, size.height), radius, radius, tip = tip)
    val glass = agentBubbleGlass(-tip.depth, size.height)
    onDrawBehind {
        clipRect(top = -tip.depth - stroke, bottom = 0f) {
            drawPath(outline, glass)
            drawPath(outline, AgentBubbleBorderColor, style = Stroke(stroke, join = StrokeJoin.Round))
        }
    }
}
