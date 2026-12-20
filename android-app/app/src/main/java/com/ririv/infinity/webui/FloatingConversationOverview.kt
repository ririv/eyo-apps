package com.ririv.infinity.webui

import com.ririv.infinity.webui.NativeAppServerClient.ThreadSummary
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/** Reads overview facts directly from the host; it does not depend on the WebView. */
internal class FloatingConversationOverview(private val client: NativeAppServerClient) {
    val statuses = FloatingConversationStatuses()

    suspend fun refreshLoaded(visible: List<ThreadSummary>, selected: () -> String?) {
        val loaded = client.loadedThreadIds()
        val visibleById = visible.associateBy { it.id }
        // 已加载但不在列表里的线程可能是子 Agent。读取元数据，不加载历史正文。
        val loadedThreads = query(loaded) { visibleById[it] ?: client.readThread(it) }
        (visible + loadedThreads).forEach { thread ->
            if (statuses.entry(thread.id) == null) statuses.remember(thread)
        }
        for (thread in loadedThreads) ensureAncestors(thread)
        val relevant = loadedThreads.filter { thread -> statuses.ancestors(thread.id).any(visibleById::containsKey) }
        val activeTerminals = query(relevant) { it.id to client.hasBackgroundTerminal(it.id) }.toMap()
        val all = (visible + relevant).associateBy { it.id }
        val pending = client.pendingThreadIds(all.keys.toList())
        for (id in statuses.terminalIds() - loaded) statuses.close(id)
        for ((id, thread) in all) {
            statuses.update(FloatingConversationStatuses.Entry(thread, activeTerminals[id] == true, id in pending), selected())
        }
    }

    suspend fun observe(event: JSONObject, selected: () -> String?) {
        val params = event.getJSONObject("params")
        val id = params.getString("threadId")
        when (event.getString("method")) {
            "thread/closed" -> statuses.close(id)
            "thread/archived", "thread/deleted" -> statuses.remove(id)
            "thread/status/changed" -> {
                val status = params.getJSONObject("status")
                when (val activity = parseNativeThreadActivity(status)) {
                    NativeThreadActivity.NOT_LOADED, NativeThreadActivity.UNAVAILABLE -> statuses.close(id)
                    else -> {
                        val before = ensure(id)
                        // idle 可能比 turn/completed 早。要在一次投影中同时确认轮次和终端。
                        val terminal = if (!before.terminal && before.thread.activity == NativeThreadActivity.ACTIVE &&
                            activity == NativeThreadActivity.IDLE) client.hasBackgroundTerminal(id) else before.terminal
                        statuses.update(before.copy(thread = before.thread.copy(
                            activity = activity, waitingForUser = nativeThreadWaitsForUser(status),
                        ), terminal = terminal), selected())
                    }
                }
            }
            "turn/completed" -> refreshActivity(id, selected, terminal = true, pending = true)
            "item/completed" -> {
                val item = params.getJSONObject("item")
                if (item.getString("type") == "commandExecution") {
                    refreshActivity(id, selected, terminal = true, pending = false)
                } else {
                    val childId = item.getString("agentThreadId")
                    check(ensure(childId).thread.parentThreadId == id) { "子 Agent 创建通知与父会话不一致" }
                    refreshActivity(childId, selected, terminal = false, pending = true)
                }
            }
            else -> refreshActivity(id, selected, terminal = false, pending = true)
        }
    }

    suspend fun refreshKnownTerminals(selected: () -> String?): Boolean {
        val known = statuses.terminalIds()
        if (known.isEmpty()) return false
        val loaded = client.loadedThreadIds()
        val runningById = query(known.intersect(loaded)) { it to client.hasBackgroundTerminal(it) }.toMap()
        var changed = false
        for ((id, running) in runningById) {
            if (statuses.update(checkNotNull(statuses.entry(id)).copy(terminal = running), selected())) changed = true
        }
        for (id in known - loaded) {
            statuses.close(id)
            changed = true
        }
        return changed
    }

    private suspend fun refreshActivity(id: String, selected: () -> String?, terminal: Boolean, pending: Boolean) {
        val before = ensure(id)
        val running = if (terminal) client.hasBackgroundTerminal(id) else before.terminal
        val waits = if (pending) id in client.pendingThreadIds(listOf(id)) else before.pendingRequest
        statuses.update(before.copy(terminal = running, pendingRequest = waits), selected())
    }

    private suspend fun ensure(id: String): FloatingConversationStatuses.Entry {
        if (statuses.entry(id) == null) statuses.remember(client.readThread(id))
        return checkNotNull(statuses.entry(id)).also { ensureAncestors(it.thread) }
    }

    private suspend fun ensureAncestors(thread: ThreadSummary) {
        val seen = mutableSetOf(thread.id)
        var id = thread.parentThreadId
        while (id != null) {
            check(seen.add(id)) { "浮窗会话父链存在循环" }
            id = (statuses.entry(id)?.thread ?: client.readThread(id).also(statuses::remember)).parentThreadId
        }
    }

    private suspend fun <T, R> query(values: Collection<T>, read: suspend (T) -> R): List<R> =
        values.chunked(6).flatMap { batch -> coroutineScope { batch.map { async { read(it) } }.awaitAll() } }
}
