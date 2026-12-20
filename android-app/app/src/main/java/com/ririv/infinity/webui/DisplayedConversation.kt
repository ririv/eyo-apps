package com.ririv.infinity.webui

import com.ririv.infinity.floatingchat.FloatingConversation

/** Android 进程中唯一的页面会话选择；窗口是否显示不影响它。 */
internal class DisplayedConversation(initial: FloatingConversation, private val persist: (FloatingConversation) -> Unit) {
    data class Snapshot(val conversation: FloatingConversation, val revision: Int)

    var snapshot = Snapshot(initial, 0)
        private set

    fun select(conversation: FloatingConversation): Snapshot {
        if (snapshot.conversation != conversation) {
            persist(conversation)
            snapshot = Snapshot(conversation, snapshot.revision + 1)
        }
        return snapshot
    }
}
