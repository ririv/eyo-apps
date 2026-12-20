package com.ririv.infinity.nativecomposer

import org.json.JSONArray
import org.json.JSONObject

/** 原生编辑器的草稿与提交保护，不持有会话引擎。所有位置均使用 UTF-16 单位。 */
internal class ComposerDrafts(checkpoint: String? = null) {
    data class Mention(val start: Int, val end: Int, val data: JSONObject)

    data class Content(val text: String, val mentions: List<Mention> = emptyList()) {
        fun json() =
            JSONObject()
                .put("text", text)
                .put(
                    "mentions",
                    JSONArray().apply {
                        mentions.forEach {
                            put(
                                JSONObject()
                                    .put("start", it.start)
                                    .put("end", it.end)
                                    .put("data", it.data)
                            )
                        }
                    },
                )

        companion object {
            fun parse(json: JSONObject): Content {
                val text = json.getString("text")
                val array = json.getJSONArray("mentions")
                var previousEnd = 0
                val mentions =
                    (0 until array.length()).map { index ->
                        val item = array.getJSONObject(index)
                        val start = item.getInt("start")
                        val end = item.getInt("end")
                        val data = item.getJSONObject("data")
                        require(start >= previousEnd && end > start && end <= text.length)
                        require(text.substring(start, end) == data.getString("displayName"))
                        require(data.getString("mentionType") in setOf("skill", "file"))
                        previousEnd = end
                        Mention(start, end, data)
                    }
                return Content(text, mentions)
            }
        }
    }

    data class Draft(val revision: Long, val content: Content)

    data class Submission(val id: Long, val key: String, val editorId: String, val draft: Draft)

    sealed interface Completion {
        val submission: Submission
        val draft: Draft

        data class Cleared(override val submission: Submission, override val draft: Draft) : Completion
        data class Retained(override val submission: Submission, override val draft: Draft) : Completion
    }

    private sealed interface Delivery {
        data object Idle : Delivery

        data class Submitting(val value: Submission) : Delivery
    }

    private data class Entry(var draft: Draft, var delivery: Delivery = Delivery.Idle)

    private val entries = mutableMapOf<String, Entry>()
    private var nextId = 0L

    init {
        if (checkpoint != null) {
            val json = JSONObject(checkpoint)
            json.keys().forEach { key ->
                val value = json.getJSONObject(key)
                entries[key] =
                    Entry(
                        Draft(
                            value.getLong("revision"),
                            Content.parse(value.getJSONObject("content")),
                        )
                    )
            }
        }
    }

    fun read(key: String): Draft = entry(key).draft

    fun replace(key: String, content: Content): Draft {
        val entry = entry(key)
        entry.draft = Draft(entry.draft.revision + 1, content)
        return entry.draft
    }

    fun edit(key: String, text: String, start: Int, before: Int, count: Int): Draft {
        val current = read(key).content
        require(start >= 0 && before >= 0 && count >= 0 && start + before <= current.text.length)
        require(text.length == current.text.length - before + count)
        val mentions =
            current.mentions.mapNotNull { mention ->
                when {
                    mention.end <= start -> mention
                    mention.start >= start + before ->
                        mention.copy(
                            start = mention.start + count - before,
                            end = mention.end + count - before,
                        )
                    else -> null
                }
            }
        return replace(key, Content(text, mentions))
    }

    fun insert(key: String, start: Int, end: Int, data: JSONObject): Draft {
        val current = read(key).content
        require(start >= 0 && end >= start && end <= current.text.length)
        val label = data.getString("displayName")
        val text = current.text.replaceRange(start, end, "$label ")
        val next = edit(key, text, start, end - start, label.length + 1)
        val mentions =
            (next.content.mentions + Mention(start, start + label.length, data)).sortedBy {
                it.start
            }
        return replace(key, Content(text, mentions))
    }

    fun begin(key: String, editorId: String): Submission {
        val entry = entry(key)
        check(entry.delivery == Delivery.Idle) { "草稿正在提交" }
        require(entry.draft.content.text.isNotBlank()) { "草稿为空" }
        val submission = Submission(++nextId, key, editorId, entry.draft)
        entry.delivery = Delivery.Submitting(submission)
        return submission
    }

    fun finish(id: Long, accepted: Boolean): Completion {
        val (key, entry) =
            entries.entries.first { (_, entry) ->
                (entry.delivery as? Delivery.Submitting)?.value?.id == id
            }
        val submission = (entry.delivery as Delivery.Submitting).value
        entry.delivery = Delivery.Idle
        return if (accepted && entry.draft.revision == submission.draft.revision)
            Completion.Cleared(submission, replace(key, Content("")))
        else Completion.Retained(submission, entry.draft)
    }

    fun checkpoint() =
        JSONObject()
            .apply {
                entries.forEach { (key, entry) ->
                    put(
                        key,
                        JSONObject()
                            .put("revision", entry.draft.revision)
                            .put("content", entry.draft.content.json()),
                    )
                }
            }
            .toString()

    private fun entry(key: String) = entries.getOrPut(key) { Entry(Draft(0, Content(""))) }
}
