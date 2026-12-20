package com.ririv.infinity.webui

import android.util.Log
import com.ririv.infinity.floatingchat.NativeFloatingChatHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

/** Adapts the shared native interaction service to an Activity-owned floating surface. */
internal class WorkspaceFloatingInteractions(
    private val interactions: FloatingConversationInteractions,
    private val conversationEvents: NativeConversationEvents,
    private val windows: NativeFloatingChatHost,
    private val errorMessage: String,
    private val emit: (JSONObject) -> Unit,
) {
    private data class Target(val surface: String, val thread: String?)
    private class Binding(val target: Target) {
        var pending: FloatingConversationInteractions.Pending? = null
        var feedbackRequested = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var binding: Binding? = null
    private var observer: Job? = null

    fun handle(params: JSONObject): JSONObject = when (params.getString("action")) {
        "configure" -> configure(params)
        "hide" -> windows.handle(params).also {
            if (binding?.target?.surface == params.getString("surfaceId")) unbind()
        }
        "messages", "complete", "error" -> windows.handle(params)
        else -> error("未注册副屏窗口操作")
    }

    private fun configure(params: JSONObject): JSONObject {
        require(!params.has("attention")) { "副屏待办由原生宿主提供" }
        val conversation = params.getJSONObject("conversation")
        val target = Target(params.getString("surfaceId"), when (conversation.getString("type")) {
            "unselected" -> null
            "thread" -> conversation.getString("threadId")
            else -> error("未知副屏会话")
        })
        val previous = binding
        val active = previous?.takeIf { it.target == target } ?: Binding(target)
        val result = windows.handle(params.put("attention", active.pending.attention()))
        if (previous !== active) {
            unbind()
            binding = active
            target.thread?.let { thread ->
                observer = scope.launch {
                    coroutineScope {
                        launch {
                            conversationEvents.follow(thread).collect { event ->
                                if (binding !== active) return@collect
                                try {
                                    FloatingUserCaption.fromEvent(event)?.let {
                                        windows.offerUserCaption(target.surface, thread, it.itemId, it.text)
                                    }
                                } catch (error: JSONException) {
                                    Log.w("WorkspaceFloating", "user caption event failed type=${error.javaClass.simpleName}")
                                }
                            }
                        }
                        interactions.watch(thread) { error -> report(active, error) }.collect { pending ->
                            if (binding === active) update(active, thread, pending)
                        }
                    }
                }
            }
        }
        return result
    }

    fun event(event: JSONObject) {
        if (event.getString("type") != "interaction") {
            emit(event)
            return
        }
        val active = binding?.takeIf { it.target.surface == event.getString("surfaceId") } ?: return
        val thread = active.target.thread ?: return
        scope.launch {
            val requestKey = event.getString("key")
            try {
                val reply = interactions.reply(thread, requestKey, event.getString("actionId"), event.getJSONObject("values")) {
                    binding === active && active.pending?.card?.key == requestKey
                }
                if (reply == FloatingConversationInteractions.Reply.FILE_FEEDBACK && binding === active) {
                    active.feedbackRequested = true
                    notifyFeedbackWhenIdle(active, thread)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report(active, error)
            } finally {
                windows.handle(operation(active, "completeInteraction").put("replyId", event.getLong("replyId")))
            }
        }
    }

    private fun update(active: Binding, thread: String, pending: FloatingConversationInteractions.Pending?) {
        active.pending = pending
        windows.updateWorkspaceAttention(active.target.surface, thread, pending.attention())
        notifyFeedbackWhenIdle(active, thread)
    }

    private fun notifyFeedbackWhenIdle(active: Binding, thread: String) {
        if (!active.feedbackRequested || active.pending != null) return
        active.feedbackRequested = false
        emit(JSONObject().put("type", "fileFeedback").put("surfaceId", active.target.surface).put("threadId", thread))
    }

    private fun report(active: Binding, error: Exception) {
        Log.w("WorkspaceFloating", "interaction failed type=${error.javaClass.simpleName}")
        if (binding === active) windows.handle(operation(active, "error").put("message", errorMessage))
    }

    private fun operation(active: Binding, name: String) = JSONObject().put("action", name).put("surfaceId", active.target.surface)

    private fun FloatingConversationInteractions.Pending?.attention() = this?.card?.projection ?: JSONObject().put("type", "none")

    fun unbind() {
        observer?.cancel()
        observer = null
        binding = null
    }

    fun close() {
        unbind()
        scope.cancel()
    }
}
