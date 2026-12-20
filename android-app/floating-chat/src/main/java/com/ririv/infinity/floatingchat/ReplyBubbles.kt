package com.ririv.infinity.floatingchat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.ririv.infinity.nativecomposer.ComposerPalette
import kotlinx.coroutines.delay

private val lyricStyle = TextStyle(
    color = Color.White,
    fontSize = 15.sp,
    lineHeight = 22.sp,
    fontWeight = FontWeight.Medium,
    shadow = Shadow(Color.Black.copy(alpha = .35f), Offset(0f, 2f), blurRadius = 8f),
)

private const val MAX_VISIBLE = 3

/** 展示队列不是历史存储；拥塞时仅保留最近消息，完整回复仍在主会话中。 */
internal class ReplyBubbleQueue {
    val pendingReplay = mutableStateListOf<ReplyBubble>()
    val visible = mutableStateListOf<FloatingCaption>()
    private val waiting = linkedMapOf<String, ReplyBubble>()
    private var writing: String? = null
    private enum class Source { LIVE, REPLAY }
    private val received = linkedMapOf<String, Source>()
    fun isLive(id: String) = received[id] == Source.LIVE

    fun enqueueReplay(captions: List<ReplyBubble>) {
        for (caption in captions) {
            if (remember(caption.id, Source.REPLAY)) pendingReplay.add(caption)
        }
        while (pendingReplay.size > 8) pendingReplay.removeAt(0)
    }

    fun showUserCaption(caption: UserCaption) {
        if (!remember(caption.id)) return
        waiting.clear()
        pendingReplay.clear()
        show(caption)
    }

    fun applyLive(updates: List<ReplyUpdate>) {
        // 正在生成的回复立即可见；旧的待补播片段不能稍后插到实时回复下面。
        if (updates.any { it is ReplyUpdate.Write }) pendingReplay.clear()
        for (update in updates) when (update) {
            is ReplyUpdate.Write -> {
                val caption = update.caption
                val index = visible.indexOfFirst { it.id == caption.id }
                if (index >= 0) {
                    if ((visible[index] as? ReplyBubble)?.phase == ReplyPhase.STREAMING) visible[index] = caption
                } else if (caption.id in waiting) {
                    if (waiting.getValue(caption.id).phase == ReplyPhase.STREAMING) waiting[caption.id] = caption
                } else if (remember(caption.id)) {
                    // 合并未轮到的段落，只保留各段最新快照，避免同一帧挤走尚未读完的字幕。
                    waiting[caption.id] = caption
                    while (waiting.size > 8) waiting.remove(waiting.keys.first())
                    advance()
                }
            }
            is ReplyUpdate.Remove -> {
                // 相同字幕重新可见时，允许复用该 ID；已经被播放过的完整字幕不受影响。
                if (waiting[update.id]?.phase == ReplyPhase.STREAMING) {
                    waiting.remove(update.id)
                    received.remove(update.id)
                } else if (visible.removeAll { it is ReplyBubble && it.id == update.id && it.phase == ReplyPhase.STREAMING }) {
                    received.remove(update.id)
                    release(update.id)
                }
            }
        }
    }

    private fun advance() {
        if (writing != null) return
        val next = waiting.keys.firstOrNull() ?: return
        writing = next
        show(checkNotNull(waiting.remove(next)))
    }

    fun release(id: String) {
        if (writing != id) return
        writing = null
        advance()
    }

    fun dismiss(id: String) {
        visible.removeAll { it.id == id }
        release(id)
    }

    private fun remember(id: String, source: Source = Source.LIVE): Boolean {
        if (received.putIfAbsent(id, source) != null) return false
        while (received.size > 128) received.remove(received.keys.first())
        return true
    }

    private fun show(caption: FloatingCaption) {
        visible.add(caption)
        // 留出旧字幕的淡出空间，同时限制一次涌入大量文字时的布局开销。
        while (visible.size > MAX_VISIBLE * 2) dismiss(visible.first().id)
    }

    fun showNextReplay(): ReplyBubble? {
        if (pendingReplay.isEmpty()) return null
        return pendingReplay.removeAt(0).also(::show)
    }
}

@Composable
internal fun ReplyBubbleFeed(queue: ReplyBubbleQueue, colors: ComposerPalette, modifier: Modifier) {
    LaunchedEffect(queue) {
        snapshotFlow { queue.pendingReplay.isNotEmpty() }.collect { available ->
            if (!available) return@collect
            while (queue.pendingReplay.isNotEmpty()) {
                queue.showNextReplay()
                delay(1100)
            }
        }
    }
    // 高度不受窗口约束、底对齐：多条长回复叠加超出窗口时，只从上沿裁掉正在淡出的旧回复；
    // 否则 Column 只把剩余高度留给最新一条，它会只露出开头几行。
    Column(modifier.wrapContentHeight(Alignment.Bottom, unbounded = true)) {
        val replies = queue.visible.toList()
        replies.forEachIndexed { index, reply -> key(queue, reply.id) {
            val styled = remember(reply) { (reply as? ReplyBubble)?.annotatedText() }
            val live = styled != null && queue.isLive(reply.id)
            val latest by rememberUpdatedState(styled?.text.orEmpty())
            var end by remember { mutableIntStateOf(0) }
            if (live) LaunchedEffect(Unit) {
                val cursor = CaptionReveal()
                // 读最新快照，不让连续的增量反复取消动画，也不排队回放已过期的草稿。
                snapshotFlow { latest }.collect {
                    do {
                        withFrameMillis { now -> end = cursor.advance(latest, now) }
                    } while (end < latest.length)
                }
            }
            val age = remember { Animatable(0f) }
            val rise = remember { Animatable(if (live) 1f else 0f) }
            val evict = remember { Animatable(1f) }
            val overflow = replies.size - index > MAX_VISIBLE
            val streaming = reply is ReplyBubble && (reply.phase == ReplyPhase.STREAMING || live && end < latest.length)
            LaunchedEffect(reply.id) {
                // 旧回复随占位高度匀速上移，像歌词滚动而不是被挤开。
                if (!live) rise.animateTo(1f, tween(360, easing = LinearEasing))
            }
            LaunchedEffect(reply.id, streaming) {
                // 计时只从封段开始；同一个位置的文本增量不会重播入场或触发淡出。
                if (!streaming) {
                    queue.release(reply.id)
                    age.animateTo(1f, tween(6000))
                    queue.dismiss(reply.id)
                }
            }
            // 新回复挤占名额时，最老的一条快速淡出而不是瞬间消失。
            LaunchedEffect(overflow) {
                if (!overflow) return@LaunchedEffect
                evict.animateTo(0f, tween(240))
                queue.dismiss(reply.id)
            }
            // 仿桌面歌词：没有背景，白字配黑色描边与投影，浮在任意壁纸或页面上都能看清，也几乎不遮挡下层内容。
            // 用户消息和历史补播从底边升起；实时正文直接显示，避免淡入期间遮住首字。
            Box(Modifier.align(if (reply is UserCaption) AbsoluteAlignment.Right else Alignment.Start)
                .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, (placeable.height * rise.value).roundToInt()) { placeable.place(0, 0) }
            }.padding(top = 8.dp).widthIn(max = 360.dp).graphicsLayer {
                alpha = evict.value * rise.value * when {
                    age.value > .8f -> (1f - age.value) / .2f
                    else -> 1f
                }
                translationY = -24.dp.toPx() * age.value
            }) {
                when (reply) {
                    is ReplyBubble -> {
                        val full = checkNotNull(styled)
                        val styledText = if (live && end < full.length) full.subSequence(0, end) else full
                        val stroke = with(LocalDensity.current) { Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round) }
                        BasicText(styledText, style = lyricStyle.copy(color = Color.Black.copy(alpha = .55f), drawStyle = stroke))
                        BasicText(styledText, style = lyricStyle)
                    }
                    is UserCaption -> BasicText(
                        reply.text,
                        modifier = Modifier.fillMaxWidth(.86f).wrapContentWidth(AbsoluteAlignment.Right)
                            .background(lerp(colors.surface, colors.accent, .10f).copy(alpha = .96f), RoundedCornerShape(15.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        style = lyricStyle.copy(color = colors.text, shadow = null),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } }
    }
}
