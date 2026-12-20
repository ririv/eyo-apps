package com.ririv.infinity.webui

import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * 只记录界面断开时需要宿主显式结束的服务端请求。
 *
 * 引擎连接跨页面存活，而页面重新加载会丢掉这些请求；若无人回复，等待它们的轮次会一直挂起。
 * 页面断开时由宿主代为回复：动态工具调用按失败结果返回，让 Agent 自行决定是否重试；
 * 其他已记录的请求返回 JSON-RPC 错误。不重放给新页面，避免带副作用的工具被重复执行。
 * 可恢复的交互由 Rust 宿主持有，新页面通过交互恢复接口取回原请求。
 */
class PendingServerRequests {
    // 与上游 RequestId 对齐，整数 8 与字符串 "8" 是不同的请求。
    private sealed interface RequestId {
        val value: Any

        data class Text(override val value: String) : RequestId
        data class Integer(override val value: Long) : RequestId
    }

    private val pending = ConcurrentHashMap<RequestId, String>()

    fun onEngineMessage(message: JSONObject) {
        val (id, method) = clientBoundRequest(message) ?: return
        pending[id] = method
    }

    fun onPageMessage(message: JSONObject) {
        if (message.has("method") || !message.has("id")) return
        requestId(message)?.let { pending.remove(it) }
    }

    /** 取出全部未回复请求并生成代答消息。 */
    fun abandon(): List<String> = pending.keys.mapNotNull { id ->
        pending.remove(id)?.let { method -> abandonedReply(id, method) }
    }

    companion object {
        internal fun replyWithoutClient(message: JSONObject): String? {
            val (id, method) = clientBoundRequest(message) ?: return null
            return abandonedReply(id, method)
        }

        private fun requestId(message: JSONObject): RequestId? = when (val value = message.opt("id")) {
            is String -> RequestId.Text(value)
            is Int -> RequestId.Integer(value.toLong())
            is Long -> RequestId.Integer(value)
            else -> null
        }

        private fun clientBoundRequest(message: JSONObject): Pair<RequestId, String>? {
            val method = message.optString("method")
            if (method.isEmpty()) return null
            val id = requestId(message) ?: return null
            if (ServerInteractionKind.classify(method, message.optJSONObject("params")) != null) return null
            return id to method
        }

        private fun abandonedReply(id: RequestId, method: String): String {
            val reply = JSONObject().put("jsonrpc", "2.0").put("id", id.value)
            if (method == "item/tool/call") {
                reply.put("result", JSONObject()
                    .put("success", false)
                    .put("contentItems", JSONArray().put(JSONObject()
                        .put("type", "inputText")
                        .put("text", ABANDONED_MESSAGE))))
            } else {
                reply.put("error", JSONObject().put("code", -32000).put("message", ABANDONED_MESSAGE))
            }
            return reply.toString()
        }

        private const val ABANDONED_MESSAGE = "No connected client completed this request."
    }
}
