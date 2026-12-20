package com.ririv.infinity.agentviewport

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.nativecomposer.NativeIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val AgentDockSurface = Color(0xFF17181D)
internal val AgentDockForeground = Color(0xFFF7F7FA)
private val AgentTaskBubbleGlyph = Color(0xFF273044)

internal sealed interface AgentDockFeedback {
    data class TaskName(val id: AgentViewportTaskId, val name: String) : AgentDockFeedback
    data object SwitchFailed : AgentDockFeedback
}

private sealed interface DockBubbleAppearance {
    val fill: Color
    val glyph: Color
    val diameter: Dp
    val glyphSize: Dp

    data class Tinted(override val fill: Color, override val glyph: Color) : DockBubbleAppearance {
        override val diameter get() = DockIconSize
        override val glyphSize get() = DockGlyphSize
    }

    data class Header(
        val colors: AgentViewportHeaderBubbleColors,
        override val diameter: Dp,
        override val glyphSize: Dp,
    ) : DockBubbleAppearance {
        override val fill get() = colors.surface
        override val glyph get() = colors.glyph
    }
}

/** 切换器只消费当前会话的任务投影，不持有副屏 View，也不参与副屏尺寸测量。 */
@Composable
internal fun AgentTaskDock(
    tasks: AgentViewportWindowTasks,
    slots: Int,
    headerDock: AgentHeaderDock?,
    recent: List<AgentViewportTaskId>,
    selectWindow: (AgentViewportThreadId, AgentViewportTaskId) -> Boolean,
    onFeedback: (AgentDockFeedback) -> Unit,
    placeDock: @Composable (Int?, @Composable () -> Unit) -> Unit,
) {
    var showAll by remember(tasks.threadId) { mutableStateOf(false) }
    var switching by remember(tasks.threadId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val enabled = !switching

    fun select(windowId: AgentViewportTaskId, name: String) {
        if (switching) return
        showAll = false
        if (headerDock != null) {
            headerDock.choosePreview(windowId)
            return
        }
        onFeedback(AgentDockFeedback.TaskName(windowId, name))
        if (windowId == tasks.focused) return
        switching = true
        scope.launch {
            // 激活器会等待窗口管理器回执，不能占用界面线程。
            try {
                val selected = withContext(Dispatchers.IO) { selectWindow(tasks.threadId, windowId) }
                if (!selected) onFeedback(AgentDockFeedback.SwitchFailed)
            } finally {
                switching = false
            }
        }
    }

    val limit = if (tasks.windows.size > slots && slots > 1) slots - 1 else slots
    val orderByRecency = headerDock != null || tasks.focused is AgentViewportTaskId.AndroidTask
    val ordered = if (orderByRecency) tasks.windowsByRecency(recent).take(limit) else tasks.quickWindows(recent, limit)
    val hidden = slots > 1 && ordered.size < tasks.windows.size
    val focusedIndex = ordered.indexOfFirst { it.id == tasks.focused }.takeIf { it >= 0 }
    val selected = if (headerDock == null) tasks.focused else headerDock.selectedPreview
    val density = LocalDensity.current
    val headerAppearance = headerDock?.let { dock ->
        with(density) {
            DockBubbleAppearance.Header(
                dock.colors, dock.placement.frame.height.toDp(), dock.placement.glyphSizePx.toDp(),
            )
        }
    }
    val more: @Composable (Boolean) -> Unit = { interactive ->
        val all = if (orderByRecency) tasks.windowsByRecency(recent) else tasks.windows
        DockMoreTasks(
            all, selected, showAll && interactive, enabled, interactive,
            headerAppearance ?: DockBubbleAppearance.Tinted(Color(0xFF777A85), Color.White), { showAll = it }, ::select,
        )
    }
    val bubble: @Composable (AgentViewportTask, Boolean, Float) -> Unit = { window, interactive, rearProgress ->
        val title = taskTitle(window)
        // 同类任务只换图标；真实图标载入后，气泡底色不变。
        val appearance = headerAppearance ?: DockBubbleAppearance.Tinted(taskBubbleTint(window.kind), AgentTaskBubbleGlyph)
        DockBubble(
            label = title,
            selected = window.id == selected,
            showSelection = headerDock != null,
            enabled = enabled,
            appearance = appearance,
            interactive = interactive,
            rearProgress = rearProgress,
            onClick = { select(window.id, title) },
        ) {
            AgentViewportPaneIcon(window.kind, window.icon, appearance.glyph, appearance.glyphSize)
        }
    }
    if (headerDock != null) {
        AgentHeaderTaskDock(headerDock, ordered, hidden, bubble, more)
        return
    }
    placeDock(focusedIndex) {
        Row(
            Modifier.padding(horizontal = DockSideInset),
            horizontalArrangement = Arrangement.spacedBy(DockItemGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (window in ordered) key(window.id) { bubble(window, true, 0f) }
            if (hidden) more(true)
        }
    }
}

@Composable
private fun DockMoreTasks(
    windows: List<AgentViewportTask>,
    focused: AgentViewportTaskId?,
    expanded: Boolean,
    enabled: Boolean,
    interactive: Boolean,
    appearance: DockBubbleAppearance,
    onExpanded: (Boolean) -> Unit,
    select: (AgentViewportTaskId, String) -> Unit,
) {
    val label = stringResource(R.string.agent_viewport_tasks_more)
    Box {
        DockBubble(label, expanded, enabled, appearance, interactive = interactive,
            onClick = { onExpanded(true) }) {
            NativeIcon("ellipsis", appearance.glyph, Modifier.size(appearance.glyphSize))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpanded(false) },
            containerColor = AgentDockSurface,
            shape = RoundedCornerShape(16.dp),
        ) {
            for (window in windows) key(window.id) {
                val selected = window.id == focused
                val title = taskTitle(window)
                Row(
                    Modifier.widthIn(min = 200.dp, max = 280.dp).heightIn(min = 48.dp)
                        .semantics { this.selected = selected }
                        .clickable(enabled = enabled, role = Role.Button) { select(window.id, title) }
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgentViewportPaneIcon(window.kind, window.icon, AgentDockForeground)
                    BasicText(
                        title, Modifier.weight(1f),
                        style = TextStyle(AgentDockForeground, fontSize = 14.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (selected) NativeIcon("check", AgentDockForeground, Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun DockBubble(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    appearance: DockBubbleAppearance,
    interactive: Boolean = true,
    showSelection: Boolean = false,
    rearProgress: Float = 0f,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier.size(DockButtonSize).then(if (interactive) Modifier
            .semantics {
                contentDescription = label
                this.selected = selected
            }
            .hoverable(source, enabled)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        TaskBubbleSurface(appearance, hovered = hovered,
            focused = interactive && focused,
            selected = interactive && showSelection && selected,
            rearProgress = rearProgress,
            content = icon)
    }
}

private fun taskBubbleTint(kind: AgentViewportPaneKind): Color = when (kind) {
    AgentViewportPaneKind.ANDROID -> Color(0xFFFFC9A6)
    AgentViewportPaneKind.BROWSER, AgentViewportPaneKind.DEBUG_BROWSER -> Color(0xFFA9D2FC)
    AgentViewportPaneKind.WAYLAND, AgentViewportPaneKind.VNC -> Color(0xFFDCC8F8)
}

@Composable
private fun TaskBubbleSurface(
    appearance: DockBubbleAppearance,
    hovered: Boolean,
    focused: Boolean = false,
    selected: Boolean = false,
    rearProgress: Float = 0f,
    content: @Composable () -> Unit,
) {
    val fill = if (hovered) lerp(appearance.fill, appearance.glyph, .1f) else appearance.fill
    val insetHighlight = when (appearance) {
        is DockBubbleAppearance.Header -> Modifier
        is DockBubbleAppearance.Tinted ->
            Modifier.innerShadow(CircleShape, Shadow(2.dp, color = Color(0x44FFFFFF), offset = DpOffset(0.dp, 1.dp)))
    }
    Box(
        Modifier.size(appearance.diameter)
            .dropShadow(CircleShape, Shadow(5.dp, color = Color(0x33000000), offset = DpOffset(0.dp, 2.dp)))
            .background(fill, CircleShape)
            .then(insetHighlight)
            .drawBehind {
                if (focused) drawCircle(appearance.glyph, size.width / 2 + 3.dp.toPx(), style = Stroke(2.dp.toPx()))
                else if (selected) drawCircle(appearance.glyph.copy(alpha = .65f), size.width / 2 + 2.dp.toPx(),
                    style = Stroke(1.dp.toPx()))
            },
        contentAlignment = Alignment.Center,
    ) {
        if (appearance is DockBubbleAppearance.Header) {
            // 降低叠放时后层的图标重影；展开后随位置恢复。
            Box(Modifier.graphicsLayer { alpha = 1f - rearProgress * .82f }) { content() }
        } else {
            content()
        }
    }
}

@Composable
private fun taskTitle(window: AgentViewportTask): String =
    if (window.title.isBlank()) stringResource(R.string.agent_viewport_tasks_untitled) else window.title
