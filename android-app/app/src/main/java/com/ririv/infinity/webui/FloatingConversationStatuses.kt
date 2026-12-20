package com.ririv.infinity.webui

import com.ririv.infinity.floatingchat.FloatingRowStatus
import com.ririv.infinity.webui.NativeAppServerClient.ThreadSummary

/** Track observed activity first, then fold badges into each visible ancestor. */
internal class FloatingConversationStatuses {
    data class Entry(val thread: ThreadSummary, val terminal: Boolean, val pendingRequest: Boolean) {
        val running get() = thread.activity == NativeThreadActivity.ACTIVE || terminal
        val pending get() = thread.waitingForUser || pendingRequest
    }

    private val entries = mutableMapOf<String, Entry>()
    private val unread = mutableSetOf<String>()

    fun entry(id: String): Entry? = entries[id]
    fun terminalIds(): Set<String> = entries.values.filter { it.terminal }.mapTo(mutableSetOf()) { it.thread.id }
    fun remember(thread: ThreadSummary) { entries.putIfAbsent(thread.id, Entry(thread, false, false)) }

    fun update(next: Entry, selected: String?): Boolean {
        val id = next.thread.id
        val previous = entries.put(id, next)
        if (id == selected) read(id)
        else if (previous?.running == true && !next.running) unread.add(id)
        return previous != next
    }

    fun read(id: String) { unread.remove(id) }

    fun close(id: String) {
        val old = entries[id] ?: return
        // 关闭不是一轮结束：保留父链和已观察到的未读，不新点亮未读。
        entries[id] = Entry(old.thread.copy(activity = NativeThreadActivity.NOT_LOADED, waitingForUser = false), false, false)
    }

    fun remove(id: String) {
        entries.remove(id)
        unread.remove(id)
    }

    fun ancestors(id: String): Sequence<String> = sequence {
        val seen = mutableSetOf<String>()
        var current: String? = id
        while (current != null && current in entries) {
            check(seen.add(current)) { "浮窗会话父链存在循环" }
            yield(current)
            current = entries.getValue(current).thread.parentThreadId
        }
    }

    fun project(): Map<String, FloatingRowStatus> = buildMap {
        for ((id, entry) in this@FloatingConversationStatuses.entries) {
            val badge = when {
                entry.pending -> FloatingRowStatus.PENDING
                entry.running -> FloatingRowStatus.RUNNING
                id in unread -> FloatingRowStatus.UNREAD
                else -> continue
            }
            for (ancestor in ancestors(id)) {
                if (priority(badge) > priority(get(ancestor))) put(ancestor, badge)
            }
        }
    }

    private fun priority(status: FloatingRowStatus?) = when (status) {
        null, FloatingRowStatus.NONE -> 0
        FloatingRowStatus.UNREAD -> 1
        FloatingRowStatus.RUNNING -> 2
        FloatingRowStatus.PENDING -> 3
    }
}
