package com.ririv.infinity.floatingchat

/** 用户位置独立保存，只在呈现时避让键盘和页面底栏，不把临时夹取写回拖动位置。 */
internal fun floatingWindowBottom(drag: Int, maximum: Int, bottom: Int, margin: Int, ime: Int, browser: Int): Int =
    maxOf(bottom + margin + drag.coerceIn(0, maximum), ime + browser + margin)

/** 未查看时运行结束产生未读点，不能把正常运行中的状态当作已完成。 */
internal enum class ChatActivity { IDLE, RUNNING, UNREAD }

internal fun updateChatActivity(previous: ChatActivity, running: Boolean, reading: Boolean): ChatActivity = when {
    running -> ChatActivity.RUNNING
    reading -> ChatActivity.IDLE
    previous == ChatActivity.RUNNING || previous == ChatActivity.UNREAD -> ChatActivity.UNREAD
    else -> ChatActivity.IDLE
}
