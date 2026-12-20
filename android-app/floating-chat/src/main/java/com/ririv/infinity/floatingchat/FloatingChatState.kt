package com.ririv.infinity.floatingchat

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.viewportchrome.ViewportChromeState
import com.ririv.infinity.viewportchrome.ViewportEditor
import org.json.JSONObject

internal enum class FloatingPresentation { WORKSPACE, ASSISTANT }
internal enum class ChatPanel { ICON, COMPOSER, CURRENT_TURN }
internal enum class FloatingInputMode { UNAVAILABLE, COMPOSE, READ_ONLY }

enum class FloatingRowStatus(val wireName: String) {
    NONE("none"), RUNNING("running"), PENDING("pending"), UNREAD("unread");

    companion object {
        fun parse(value: String): FloatingRowStatus =
            entries.firstOrNull { it.wireName == value } ?: error("未知浮窗会话状态")
    }
}

internal data class FloatingConfig(
    val id: String,
    val thread: FloatingConversation,
    val panel: ChatPanel,
    val title: String,
    val running: Boolean,
    val attention: FloatingAttention,
    val inputMode: FloatingInputMode,
    val hasTurn: Boolean,
    val colors: ComposerPalette,
    val pendingColor: Color,
    val commandColors: FloatingCommandPalette,
    val labels: JSONObject,
    val conversations: List<FloatingConversationItem>,
    val presentation: FloatingPresentation,
) {
    companion object {
        fun parse(value: JSONObject) = FloatingConfig(
            value.getString("surfaceId"),
            FloatingConversation.parse(value.getJSONObject("conversation")),
            when (value.getString("panel")) {
                "icon" -> ChatPanel.ICON
                "composer" -> ChatPanel.COMPOSER
                "currentTurn" -> ChatPanel.CURRENT_TURN
                else -> error("未知副屏面板")
            },
            value.getString("title"), value.getBoolean("running"),
            FloatingAttention.parse(value.getJSONObject("attention")),
            when (value.getString("inputMode")) {
                "unavailable" -> FloatingInputMode.UNAVAILABLE
                "compose" -> FloatingInputMode.COMPOSE
                "readOnly" -> FloatingInputMode.READ_ONLY
                else -> error("未知浮窗输入模式")
            },
            value.getBoolean("hasTurnContent"),
            ComposerPalette.parse(value.getJSONObject("colors")),
            Color(value.getJSONObject("colors").getInt("pending")),
            FloatingCommandPalette.parse(value.getJSONObject("commandColors")),
            value.getJSONObject("labels"),
            value.getJSONArray("conversations").let { items -> List(items.length()) { index ->
                val item = items.getJSONObject(index)
                FloatingConversationItem(item.getString("id"), item.getString("title"), FloatingRowStatus.parse(item.getString("status")))
            } },
            when (value.getString("presentation")) {
                "workspace" -> FloatingPresentation.WORKSPACE
                "assistant" -> FloatingPresentation.ASSISTANT
                else -> error("未知原生窗口呈现方式")
            },
        )
    }
}

internal data class FloatingConversationItem(val id: String, val title: String, val status: FloatingRowStatus)

internal sealed interface PendingPanel {
    data object Idle : PendingPanel
    data class Awaiting(val id: Long, val previous: ChatPanel) : PendingPanel
}

/** 会话投影与面板回执；窗口位置、拖动和键盘动画只由 NativeChatWindows 持有。 */
internal class FloatingChatState(config: FloatingConfig, activity: ChatActivity) {
    var config by mutableStateOf(config)
    var panel by mutableStateOf(config.panel)
    var activity by mutableStateOf(activity)
    var reading by mutableStateOf(false)
    var pending: PendingPanel by mutableStateOf(PendingPanel.Idle)
    var pendingReply by mutableStateOf<FloatingReply>(FloatingReply.Idle)
    var chrome: ViewportChromeState by mutableStateOf(ViewportChromeState.Inactive)
    val visiblePanel get() = if (chrome.editing(ViewportEditor.ADDRESS)) ChatPanel.ICON else panel
    val replies = ReplyBubbleQueue()
}
