package com.ririv.infinity.webui

import org.json.JSONObject

/** Projects accepted, live user text without replaying history or formatting it as Markdown. */
internal data class FloatingUserCaption(val itemId: String, val text: String) {
    companion object {
        fun fromEvent(event: JSONObject): FloatingUserCaption? {
            if (event.getString("method") != "item/completed") return null
            val item = event.getJSONObject("params").getJSONObject("item")
            if (item.getString("type") != "userMessage") return null
            val content = item.getJSONArray("content")
            val text = buildString {
                for (index in 0 until content.length()) {
                    val part = content.getJSONObject(index)
                    if (part.getString("type") != "text") continue
                    val line = part.getString("text").trim()
                    if (line.isEmpty()) continue
                    if (isNotEmpty()) append('\n')
                    append(line, 0, minOf(line.length, MAX_LENGTH + 1 - length))
                    if (length > MAX_LENGTH) break
                }
            }
            if (text.isEmpty()) return null
            val preview = if (text.length <= MAX_LENGTH) text else {
                val limit = if (Character.isHighSurrogate(text[MAX_LENGTH - 1])) MAX_LENGTH - 1 else MAX_LENGTH
                text.take(limit).trimEnd() + "…"
            }
            return FloatingUserCaption(item.getString("id"), preview)
        }

        private const val MAX_LENGTH = 512
    }
}
