package com.ririv.infinity.webui

import org.json.JSONObject

/** Android 本地待办追加到同一快照；决策仍由发布待办的模块验证和消费。 */
internal class ConversationHostInteractions(
    private val pendingFor: (String) -> List<JSONObject>,
) {
    fun append(request: JSONObject, reply: String): String {
        val response = JSONObject(reply)
        if (response.has("error")) return reply
        val hostRequests = response.getJSONObject("result").getJSONArray("hostRequests")
        val threadIds = request.getJSONObject("params").getJSONArray("threadIds")
        (0 until threadIds.length()).map(threadIds::getString).distinct().forEach { thread ->
            pendingFor(thread).forEach { hostRequests.put(it) }
        }
        return response.toString()
    }

    companion object {
        const val RESTORE_METHOD = "ext/interaction/restore"
        const val CHANGED_METHOD = "host/interaction/changed"
    }
}
