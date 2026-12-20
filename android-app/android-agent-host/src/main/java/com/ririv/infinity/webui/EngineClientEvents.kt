package com.ririv.infinity.webui

import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/**
 * 原生工具优先消费自己拥有的请求；未消费的请求只交给一个界面客户端。
 * 无副作用的通知另行投影给原生状态观察者，不为它登记第二个 Rust 回调。
 */
internal class EngineClientEvents(
    private val observeNotification: (JSONObject) -> Unit,
    private val handleNativeEvent: (JSONObject) -> Boolean,
    private val rejectUnattendedRequest: (String) -> Unit,
) {
    private class Client(val deliver: (String, JSONObject?) -> Unit)

    private val client = AtomicReference<Client?>(null)

    fun bindClient(deliver: (String, JSONObject?) -> Unit): AutoCloseable {
        val binding = Client(deliver)
        check(client.compareAndSet(null, binding)) { "已有处理服务端请求的界面客户端" }
        return AutoCloseable { client.compareAndSet(binding, null) }
    }

    fun dispatch(payload: String, observe: (JSONObject) -> Unit = {}) {
        val event = runCatching { JSONObject(payload) }.getOrNull()
        if (event != null) {
            if (!event.has("id") && event.optString("method").isNotEmpty()) observeNotification(event)
            if (handleNativeEvent(event)) return
            observe(event)
        }
        val binding = client.get()
        if (binding != null) {
            // 未解析的载荷也保留原样交给客户端的诊断路径。
            binding.deliver(payload, event)
        } else if (event != null) {
            // 已由 Rust 保存的交互保持待处理，其余请求不能无声丢弃。
            PendingServerRequests.replyWithoutClient(event)?.let(rejectUnattendedRequest)
        }
    }
}
