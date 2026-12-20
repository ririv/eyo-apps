package com.ririv.infinity.floatingchat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.ComposerPalette

internal class FloatingTooltipAnchor(val label: String, val x: Int)

/** 同一 Compose 树内绘制，不创建 Popup 窗口、不占用按钮行的布局空间。 */
@Composable
internal fun FloatingActionTooltip(anchor: FloatingTooltipAnchor, colors: ComposerPalette, modifier: Modifier) {
    val background = colors.surface.copy(alpha = 1f)
    val shape = RoundedCornerShape(8.dp)
    Layout(
        modifier = modifier.clearAndSetSemantics { },
        content = {
            BasicText(
                anchor.label,
                modifier = Modifier.background(background, shape).border(1.dp, colors.borderPopover, shape)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                style = TextStyle(color = colors.text, fontSize = 12.sp),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Canvas(Modifier) {
                val tip = Offset(size.width / 2, size.height)
                val tail = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(tip.x, tip.y)
                    lineTo(size.width, 0f)
                    close()
                }
                drawPath(tail, background)
                drawLine(colors.borderPopover, Offset.Zero, tip, 1.dp.toPx(), StrokeCap.Round)
                drawLine(colors.borderPopover, tip, Offset(size.width, 0f), 1.dp.toPx(), StrokeCap.Round)
            }
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val label = children[0].measure(Constraints(maxWidth = minOf(width, 248.dp.roundToPx())))
        val tail = children[1].measure(Constraints.fixed(10.dp.roundToPx(), 5.dp.roundToPx()))
        val x = (anchor.x - label.width / 2).coerceIn(0, width - label.width)
        val tailInset = minOf(6.dp.roundToPx(), (label.width - tail.width) / 2)
        val tailX = (anchor.x - tail.width / 2).coerceIn(
            x + tailInset,
            x + label.width - tail.width - tailInset,
        )
        val tailY = -tail.height - 1.dp.roundToPx()
        layout(width, constraints.maxHeight) {
            label.place(x, tailY - label.height + 1.dp.roundToPx())
            tail.place(tailX, tailY)
        }
    }
}
