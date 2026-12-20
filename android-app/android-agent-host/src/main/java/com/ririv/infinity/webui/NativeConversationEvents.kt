package com.ririv.infinity.webui

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import org.json.JSONObject

/** 被动观察，不接管网页正在处理的服务端请求。 */
class NativeConversationEvents internal constructor() {
    private class Listener(val thread: String, val publish: (JSONObject) -> Unit)
    private val listeners = ConcurrentHashMap.newKeySet<Listener>()
    private val overviewListeners = ConcurrentHashMap.newKeySet<(JSONObject) -> Unit>()

    fun follow(thread: String, onSubscribed: () -> Unit = {}): Flow<JSONObject> = callbackFlow {
        val listener = Listener(thread) { trySend(it) }
        listeners.add(listener)
        onSubscribed()
        awaitClose { listeners.remove(listener) }
    }.buffer(Channel.UNLIMITED)

    /** 列表只订阅低频状态和待办变化，不接收正文或工具输出。 */
    fun followOverview(onSubscribed: () -> Unit = {}): Flow<JSONObject> = callbackFlow {
        val listener: (JSONObject) -> Unit = { trySend(it) }
        overviewListeners.add(listener)
        onSubscribed()
        awaitClose { overviewListeners.remove(listener) }
    }.buffer(Channel.UNLIMITED)

    internal fun observe(message: JSONObject) {
        val method = message.optString("method")
        val params = message.optJSONObject("params") ?: return
        if (method !in visibleMethods && ServerInteractionKind.classify(method, params) == null) return
        val thread = params.optString("threadId")
        if (thread.isEmpty()) return
        listeners.forEach { if (it.thread == thread) it.publish(message) }
        if (method in overviewMethods || changesPendingInteractions(message) ||
            method == "item/completed" && params.optJSONObject("item")?.let {
                it.optString("type") == "commandExecution" ||
                    it.optString("type") == "subAgentActivity" && it.optString("kind") == "started"
            } == true) {
            overviewListeners.forEach { it(message) }
        }
    }

    companion object {
        fun changesPendingInteractions(event: JSONObject): Boolean = event.has("id") ||
            when (event.getString("method")) {
                ConversationHostInteractions.CHANGED_METHOD, "serverRequest/resolved", "turn/completed" -> true
                "item/started" -> event.getJSONObject("params").optJSONObject("item")?.optString("type") == "fileChange"
                else -> false
            }

        private val visibleMethods = setOf(
            "turn/started", "turn/completed", "thread/status/changed", "item/started",
            "item/completed", "item/agentMessage/delta", "serverRequest/resolved",
            "thread/closed", "thread/archived", "thread/deleted",
            ConversationHostInteractions.CHANGED_METHOD,
        )
        private val overviewMethods = setOf("thread/status/changed", "thread/closed", "thread/archived", "thread/deleted")
    }
}
