package com.ririv.infinity.nativecomposer

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale

/** 使用与 Web 图标相同的 24 单位坐标，不引入 Material 默认外观。 */
@Composable
fun NativeIcon(symbol: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val path = Path()
            val stroke =
                Stroke(
                    if (symbol == "send") 2.4f else if (symbol == "ellipsis") 2.5f else 1.8f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
            fun line(x: Float, y: Float, xx: Float, yy: Float) {
                path.moveTo(x, y)
                path.lineTo(xx, yy)
            }
            when (symbol) {
                "ellipsis" -> {
                    for (x in listOf(5f, 12f, 19f)) drawCircle(color, 1.25f, Offset(x, 12f))
                    return@scale
                }
                "message" -> {
                    path.moveTo(7.9f, 20f)
                    path.cubicTo(14f, 23f, 22f, 18f, 22f, 12f)
                    path.cubicTo(22f, 6.5f, 17.5f, 2f, 12f, 2f)
                    path.cubicTo(6.5f, 2f, 2f, 6.5f, 2f, 12f)
                    path.cubicTo(2f, 13.5f, 2.7f, 15.2f, 4f, 16.1f)
                    path.lineTo(2f, 22f)
                    path.close()
                }
                "loader" -> {
                    drawArc(color, 0f, 288f, false, Offset(3f, 3f), Size(18f, 18f), style = stroke)
                    return@scale
                }
                "clock" -> {
                    drawCircle(color, 8f, Offset(12f, 12f), style = stroke)
                    line(12f, 7.5f, 12f, 12f)
                    line(12f, 12f, 15f, 13.75f)
                }
                "circle-alert" -> {
                    drawCircle(color, 10f, Offset(12f, 12f), style = stroke)
                    line(12f, 8f, 12f, 12f)
                    drawCircle(color, .9f, Offset(12f, 16f))
                }
                "plus" -> {
                    line(12f, 5f, 12f, 19f)
                    line(5f, 12f, 19f, 12f)
                }
                "send" -> {
                    line(12f, 19f, 12f, 5f)
                    path.moveTo(5f, 12f)
                    path.lineTo(12f, 5f)
                    path.lineTo(19f, 12f)
                }
                "stop" -> {
                    drawRoundRect(color, Offset(3f, 3f), Size(18f, 18f), CornerRadius(2f))
                    return@scale
                }
                "play" -> {
                    path.moveTo(8f, 5f)
                    path.lineTo(19f, 12f)
                    path.lineTo(8f, 19f)
                    path.close()
                    drawPath(path, color)
                    return@scale
                }
                "minus" -> line(5f, 12f, 19f, 12f)
                "minimize" -> {
                    path.moveTo(4f, 14f)
                    path.lineTo(10f, 14f)
                    path.lineTo(10f, 20f)
                    path.moveTo(20f, 10f)
                    path.lineTo(14f, 10f)
                    path.lineTo(14f, 4f)
                    line(14f, 10f, 21f, 3f)
                    line(3f, 21f, 10f, 14f)
                }
                "external-link" -> {
                    path.moveTo(13f, 5f)
                    path.lineTo(19f, 5f)
                    path.lineTo(19f, 11f)
                    line(19f, 5f, 10f, 14f)
                    path.moveTo(10f, 6f)
                    path.lineTo(5f, 6f)
                    path.lineTo(5f, 19f)
                    path.lineTo(18f, 19f)
                    path.lineTo(18f, 14f)
                }
                "search" -> {
                    drawCircle(color, 7f, Offset(11f, 11f), style = stroke)
                    line(16.65f, 16.65f, 21f, 21f)
                }
                "close" -> {
                    line(6f, 6f, 18f, 18f)
                    line(18f, 6f, 6f, 18f)
                }
                "check" -> {
                    path.moveTo(5f, 12f)
                    path.lineTo(10f, 17f)
                    path.lineTo(19f, 7f)
                }
                "arrow-left" -> {
                    line(19f, 12f, 5f, 12f)
                    path.moveTo(12f, 19f)
                    path.lineTo(5f, 12f)
                    path.lineTo(12f, 5f)
                }
                "arrow-right" -> {
                    line(5f, 12f, 19f, 12f)
                    path.moveTo(12f, 5f)
                    path.lineTo(19f, 12f)
                    path.lineTo(12f, 19f)
                }
                "back" -> {
                    path.moveTo(15f, 5f)
                    path.lineTo(8f, 12f)
                    path.lineTo(15f, 19f)
                }
                "forward" -> {
                    path.moveTo(9f, 5f)
                    path.lineTo(16f, 12f)
                    path.lineTo(9f, 19f)
                }
                "up" -> {
                    path.moveTo(5f, 15f)
                    path.lineTo(12f, 8f)
                    path.lineTo(19f, 15f)
                }
                "down" -> {
                    path.moveTo(5f, 9f)
                    path.lineTo(12f, 16f)
                    path.lineTo(19f, 9f)
                }
                "full" -> {
                    path.moveTo(8f, 3f)
                    path.lineTo(3f, 3f)
                    path.lineTo(3f, 8f)
                    path.moveTo(16f, 3f)
                    path.lineTo(21f, 3f)
                    path.lineTo(21f, 8f)
                    path.moveTo(21f, 16f)
                    path.lineTo(21f, 21f)
                    path.lineTo(16f, 21f)
                    path.moveTo(8f, 21f)
                    path.lineTo(3f, 21f)
                    path.lineTo(3f, 16f)
                }
                "reload" -> {
                    drawArc(color, 50f, 290f, false, Offset(4f, 4f), Size(16f, 16f), style = stroke)
                    path.moveTo(20f, 4f)
                    path.lineTo(20f, 10f)
                    path.lineTo(14f, 10f)
                }
                "folder" -> {
                    path.moveTo(3f, 7f)
                    path.lineTo(3f, 19f)
                    path.lineTo(21f, 19f)
                    path.lineTo(21f, 7f)
                    path.lineTo(12f, 7f)
                    path.lineTo(10f, 4f)
                    path.lineTo(3f, 4f)
                    path.close()
                }
                "steer" -> {
                    line(5f, 5f, 5f, 13f)
                    line(5f, 13f, 19f, 13f)
                    path.moveTo(14f, 8f)
                    path.lineTo(19f, 13f)
                    path.lineTo(14f, 18f)
                }
                "context" -> {
                    drawCircle(color, 8f, Offset(12f, 12f), style = stroke)
                    return@scale
                }
                "plan" -> {
                    for (y in listOf(6f, 12f, 18f)) {
                        line(8f, y, 20f, y)
                        line(3f, y, 4f, y)
                    }
                }
                "device" -> {
                    drawRoundRect(
                        color,
                        Offset(3f, 4f),
                        Size(18f, 13f),
                        CornerRadius(2f),
                        style = stroke,
                    )
                    line(8f, 21f, 16f, 21f)
                    line(12f, 17f, 12f, 21f)
                }
                else -> error("未知原生图标：$symbol")
            }
            drawPath(path, color, style = stroke)
        }
    }
}
