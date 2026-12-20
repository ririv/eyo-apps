package com.ririv.infinity.floatingchat

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeControlButton
import com.ririv.infinity.nativecomposer.NativeIcon

internal const val FLOATING_CHAT_HEADER_HEIGHT_DP = 44
private const val CHOOSER_MS = 220
private const val CONVERSATION_REORDER_MS = 160
private val chooserEnter = expandVertically(tween(CHOOSER_MS, easing = FastOutSlowInEasing), expandFrom = Alignment.Top) +
    fadeIn(tween(CHOOSER_MS))
private val chooserExit = shrinkVertically(tween(CHOOSER_MS, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top) +
    fadeOut(tween(CHOOSER_MS / 2))
internal val floatingDetailEnter = chooserEnter
internal val floatingDetailExit = chooserExit

@Composable
internal fun FloatingChatCard(
    state: FloatingChatState,
    context: Context,
    host: NativeFloatingChatHost,
    choosing: Boolean,
    setChoosing: (Boolean) -> Unit,
    query: String,
    setQuery: (String) -> Unit,
    move: Modifier,
    composer: @Composable () -> Unit,
    onResizeAnimationStart: () -> Unit,
    onResizeAnimationEnd: () -> Unit,
    onMinimize: () -> Unit,
) {
    val colors = state.config.colors
    val waiting = state.config.attention as? FloatingAttention.Waiting
    val inputVisible = !choosing && waiting == null && state.config.thread is FloatingConversation.Thread
    val showComposer = inputVisible && state.config.inputMode == FloatingInputMode.COMPOSE
    val list = remember { MutableTransitionState(choosing) }.apply { targetState = choosing }
    val input = remember { MutableTransitionState(showComposer) }.apply { targetState = showComposer }
    val permission = remember(waiting?.key) { MutableTransitionState<FloatingPermissionGroup.Kind?>(null) }
    val commandExpansion = remember(waiting?.key) { MutableTransitionState(false) }
    LaunchedEffect(state, choosing) { if (choosing) host.conversationPickerOpened(state) }
    LaunchedEffect(list, input, permission, commandExpansion) {
        snapshotFlow { list.isIdle && input.isIdle && permission.isIdle && commandExpansion.isIdle }.collect { if (it) onResizeAnimationEnd() }
    }
    DisposableEffect(Unit) { onDispose { onResizeAnimationEnd() } }
    val listBottom by animateDpAsState(if (choosing) 6.dp else 0.dp, tween(CHOOSER_MS, easing = FastOutSlowInEasing),
        label = "chooser-bottom")
    Column(Modifier.fillMaxWidth().background(colors.glass.copy(alpha = 1f), RoundedCornerShape(18.dp))
        .padding(bottom = listBottom)) {
        // 头部一行：会话切换与最小化；空白处可上下拖动整张卡片。
        Row(Modifier.fillMaxWidth().height(FLOATING_CHAT_HEADER_HEIGHT_DP.dp).then(move).padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            NativeControlButton(context.getString(R.string.floating_chat_select_conversation),
                modifier = Modifier.weight(1f).fillMaxHeight(), onClick = { setChoosing(!choosing) }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(state.config.title, modifier = Modifier.weight(1f, fill = false), maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                    NativeIcon(if (choosing) "up" else "down", colors.muted, Modifier.size(14.dp))
                }
            }
            if (state.config.thread is FloatingConversation.Thread) {
                HeaderButton(state.config.labels.getString("full"), "external-link", colors) {
                    host.returnChat(state)
                }
            }
            HeaderButton(state.config.labels.getString("minimize"), "minimize", colors) {
                onMinimize()
            }
        }
        // 会话列表展开与输入栏收起同时进行，卡片高度随之平滑变化；窗口位置在 onMeasure 中逐帧锚定顶边。
        AnimatedVisibility(list, enter = chooserEnter, exit = chooserExit) { Column {
            // 搜索与新建共用一行，新建按钮不占用搜索框输入区域。
            Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(44.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).fillMaxHeight().background(colors.border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NativeIcon("search", colors.muted, Modifier.size(16.dp))
                    BasicTextField(query, onValueChange = setQuery, singleLine = true,
                        textStyle = TextStyle(color = colors.text, fontSize = 14.sp), modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            Box { if (query.isEmpty()) BasicText(context.getString(R.string.floating_chat_search_conversation),
                                style = TextStyle(color = colors.muted, fontSize = 14.sp)); inner() }
                        })
                }
                NativeControlButton(context.getString(R.string.floating_chat_new_conversation),
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(colors.border),
                    onClick = { host.newConversation(state) }) {
                    NativeIcon("plus", colors.text, Modifier.size(18.dp))
                }
            }
            val listState = rememberLazyListState()
            val incoming = state.config.conversations
            var displayed by remember { mutableStateOf(incoming) }
            var touching by remember { mutableStateOf(false) }
            val canReorder = !touching && !listState.isScrollInProgress
            // 新快照可以在列表展开后返回；触摸、长按和惯性滚动结束前沿用当前行位置。
            SideEffect {
                if (canReorder && displayed != incoming) {
                    // 在顶部时要看到新排到首位的会话；读到中间时由列表保留当前行。
                    if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 &&
                        displayed.firstOrNull()?.id != incoming.firstOrNull()?.id) {
                        listState.requestScrollToItem(0)
                    }
                    displayed = incoming
                }
            }
            val matches = displayed.filter { it.title.contains(query, ignoreCase = true) }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).padding(horizontal = 12.dp, vertical = 4.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            touching = true
                            try {
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                } while (event.changes.any { it.pressed })
                            } finally {
                                touching = false
                            }
                        }
                    },
                state = listState,
            ) {
                items(matches, key = { it.id }) { item ->
                    val selected = state.config.thread == FloatingConversation.Thread(item.id)
                    val statusLabel = if (item.status == FloatingRowStatus.NONE) null
                        else state.config.labels.getString(item.status.wireName)
                    NativeControlButton(item.title, modifier = Modifier.animateItem(
                        fadeInSpec = null,
                        placementSpec = tween(CONVERSATION_REORDER_MS, easing = LinearOutSlowInEasing),
                        fadeOutSpec = null,
                    ).zIndex(if (matches.first().id == item.id) 1f else 0f).fillMaxWidth().height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        // 行交错时由卡片原有底色遮住下面的文字，静止时仍和卡片连成一块。
                        .background(colors.glass.copy(alpha = 1f))
                        .background(if (selected) colors.border else Color.Transparent)
                        .semantics { if (statusLabel != null) stateDescription = statusLabel }, onClick = {
                        setChoosing(false)
                        host.selectConversation(state, item.id)
                    }) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            FloatingConversationIndicator(item.status, colors, state.config.pendingColor)
                            Spacer(Modifier.width(8.dp))
                            BasicText(item.title, modifier = Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = TextStyle(color = colors.text, fontSize = 14.sp))
                            if (selected) NativeIcon("check", colors.text, Modifier.size(16.dp))
                        }
                    }
                }
                if (matches.isEmpty()) item {
                    BasicText(context.getString(R.string.floating_chat_no_conversations),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        style = TextStyle(color = colors.muted, fontSize = 14.sp))
                }
            }
        } }
        AnimatedVisibility(!choosing && waiting != null, enter = chooserEnter, exit = chooserExit) {
            waiting?.let { request ->
                FloatingInteractionCard(
                    request, colors, state.config.pendingColor, state.pendingReply == FloatingReply.Idle, permission,
                    commandExpansion, state.config.commandColors,
                    onCommandToggle = {
                        // 与权限详情共用窗口锚定；高度动画只改变窗口内的卡片。
                        onResizeAnimationStart()
                        commandExpansion.targetState = !commandExpansion.targetState
                    },
                    onPermissionClick = { kind ->
                        // 展开的是卡片内部内容，动画期间不要逐帧重设系统窗口高度。
                        onResizeAnimationStart()
                        permission.targetState = if (permission.targetState == kind) null else kind
                    },
                ) { action, values ->
                    host.respondInteraction(state, request.key, action.id, values)
                }
            }
        }
        AnimatedVisibility(input, enter = chooserEnter, exit = chooserExit) { composer() }
        AnimatedVisibility(inputVisible && state.config.inputMode == FloatingInputMode.READ_ONLY,
            enter = chooserEnter, exit = chooserExit) {
            BasicText(state.config.labels.getString("readOnly"),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = TextStyle(color = colors.secondary, fontSize = 13.sp))
        }
    }
}

@Composable
private fun HeaderButton(
    label: String,
    symbol: String,
    colors: ComposerPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    NativeControlButton(label, modifier = modifier.size(40.dp).clip(RoundedCornerShape(10.dp)), onClick = onClick) {
        NativeIcon(symbol, colors.muted, Modifier.size(16.dp))
    }
}
