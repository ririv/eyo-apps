package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.R
import com.ririv.infinity.floatingchat.FloatingConversation
import com.ririv.infinity.floatingchat.FloatingRowStatus
import org.json.JSONArray
import org.json.JSONObject

/** 原生窗和应用内副屏仍共用同一张卡片与输入栏。 */
internal class FloatingAssistantPresentation(
    private val context: Context,
    private val palette: () -> JSONObject,
    private val commandPalette: () -> JSONObject,
) {
    fun projection(
        selected: NativeAppServerClient.ThreadSummary?, choices: List<NativeAppServerClient.ThreadSummary>,
        panel: String, interaction: JSONObject?,
        statusFor: (NativeAppServerClient.ThreadSummary) -> FloatingRowStatus,
    ): JSONObject = JSONObject()
        .put("surfaceId", surface).put("presentation", "assistant")
        .put("conversation", conversation(selected).toJson()).put("panel", panel)
        .put("title", selected?.let(::title) ?: s(R.string.floating_assistant_choose_thread))
        .put("running", selected?.activity == NativeThreadActivity.ACTIVE)
        .put("attention", interaction ?: JSONObject().put("type", "none"))
        .put("inputMode", if (selected == null) "unavailable" else if (selected.acceptsInput) "compose" else "readOnly")
        .put("hasTurnContent", false).put("colors", palette())
        .put("commandColors", commandPalette())
        .put("conversations", JSONArray(choices.map {
            JSONObject().put("id", it.id).put("title", title(it)).put("status", statusFor(it).wireName)
        }))
        .put("labels", JSONObject()
            .put("open", s(R.string.floating_assistant_open)).put("expand", s(R.string.floating_assistant_open))
            .put("collapse", s(R.string.floating_assistant_minimize)).put("minimize", s(R.string.floating_assistant_minimize))
            .put("full", s(R.string.floating_assistant_full_chat)).put("menu", s(R.string.floating_assistant_manage))
            .put("external", s(R.string.floating_widget_name)).put("running", s(R.string.floating_assistant_running))
            .put("pending", s(R.string.floating_assistant_pending))
            .put("unread", s(R.string.floating_assistant_unread)).put("readOnly", s(R.string.floating_assistant_read_only)))

    fun composer(selected: NativeAppServerClient.ThreadSummary, busy: Boolean): JSONObject {
        val send = action("send", R.string.floating_assistant_send)
        val stop = if (selected.activity == NativeThreadActivity.ACTIVE) action("stop", R.string.floating_assistant_stop) else JSONObject.NULL
        return JSONObject()
            .put("editorId", editorId(selected.id))
            .put("document", JSONObject().put("type", "thread").put("threadId", selected.id).toString())
            .put("placeholder", s(R.string.floating_assistant_input)).put("label", s(R.string.floating_assistant_input))
            .put("presentation", JSONObject().put("variant", "compact").put("shape", "embedded")
                .put("visibility", "visible").put("busy", busy).put("controls", JSONArray()).put("colors", palette())
                .put("primary", JSONObject().put("empty", stop).put("filled", send).put("secondary", JSONObject.NULL)))
    }

    private fun action(id: String, label: Int) = JSONObject()
        .put("type", "action").put("id", id).put("icon", id).put("label", s(label)).put("enabled", true)

    private fun title(thread: NativeAppServerClient.ThreadSummary) =
        thread.title.takeUnless(String::isBlank) ?: s(R.string.floating_assistant_untitled_thread)

    private fun s(id: Int) = context.getString(id)

    companion object {
        const val surface = "android-native-floating-assistant"
        fun editorId(thread: String) = "android-floating-editor:$thread"
        fun conversation(selected: NativeAppServerClient.ThreadSummary?): FloatingConversation =
            selected?.let { FloatingConversation.Thread(it.id) } ?: FloatingConversation.Unselected

    }
}
