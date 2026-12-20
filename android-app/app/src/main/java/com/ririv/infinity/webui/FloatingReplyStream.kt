package com.ririv.infinity.webui

import org.json.JSONArray
import org.json.JSONObject

/** Plays only reply events received after binding, without replaying history. */
internal class FloatingReplyStream {
    private enum class Origin { OBSERVED_START, ALREADY_STREAMING }
    private data class Draft(
        val origin: Origin,
        val markdown: FloatingCaptionMarkdown = FloatingCaptionMarkdown(),
        var index: Int = 0,
        var consumed: Int = 0,
        var preview: List<FloatingCaptionMarkdown.Run> = emptyList(),
    )
    private val items = mutableMapOf<String, Draft>()

    fun accept(event: JSONObject): List<JSONObject> {
        val method = event.getString("method")
        val params = event.getJSONObject("params")
        return when (method) {
            "turn/started", "turn/completed" -> items.flatMap { (id, draft) ->
                drain(id, draft, finish = true)
            }.also { items.clear() }
            "item/started" -> emptyList<JSONObject>().also {
                val item = params.getJSONObject("item")
                if (item.optString("type") == "agentMessage") items.putIfAbsent(item.getString("id"), Draft(Origin.OBSERVED_START))
            }
            "item/agentMessage/delta" -> {
                val id = params.getString("itemId")
                val draft = items.getOrPut(id) { Draft(Origin.ALREADY_STREAMING) }
                draft.markdown.append(params.getString("delta"))
                drain(id, draft)
            }
            "item/completed" -> {
                val item = params.getJSONObject("item")
                if (item.optString("type") != "agentMessage") return emptyList()
                val id = item.getString("id")
                val draft = items.remove(id) ?: return emptyList()
                // 只有从 item/started 开始观察，才知道完整消息中的分段偏移；中途接入不能回放历史。
                if (draft.origin == Origin.OBSERVED_START) {
                    val text = item.getString("text")
                    draft.markdown.reconcile(text.substring(minOf(draft.consumed, text.length)))
                }
                drain(id, draft, finish = true)
            }
            else -> emptyList()
        }
    }

    private fun drain(id: String, draft: Draft, finish: Boolean = false): List<JSONObject> = buildList {
        while (true) {
            val segment = draft.markdown.takeCompleted(finish) ?: break
            draft.consumed += segment.consumed
            val captionId = "$id:${draft.index++}"
            if (segment.runs.isNotEmpty()) add(message(captionId, "complete", segment.runs))
            else if (draft.preview.isNotEmpty()) add(message(captionId, "removed"))
            draft.preview = emptyList()
        }
        val captionId = "$id:${draft.index}"
        val remaining = draft.markdown.preview()
        if (remaining != draft.preview) {
            add(if (remaining.isEmpty()) message(captionId, "removed") else message(captionId, "streaming", remaining))
            draft.preview = remaining
        }
    }

    private fun message(id: String, phase: String, runs: List<FloatingCaptionMarkdown.Run> = emptyList()): JSONObject =
        JSONObject().put("id", id).put("phase", phase).also { content ->
            if (runs.isNotEmpty()) content.put("runs", JSONArray(runs.map { (text, styles) ->
                JSONObject().put("text", text).put("styles", JSONArray(styles.map { it.wireName }))
            }))
        }
}
