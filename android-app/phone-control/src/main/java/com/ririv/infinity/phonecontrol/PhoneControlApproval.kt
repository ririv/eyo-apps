package com.ririv.infinity.phonecontrol

import com.ririv.infinity.androidprivilege.PrivilegeIdentity
import com.ririv.infinity.androidprivilege.PrivilegeSource
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject

/** 待确认状态归 Android 所有；WebView 换页后可按同一个请求 ID 恢复。 */
class PhoneControlApproval(private val changed: (String) -> Unit) {
    private data class Pending(
        val id: String,
        val call: PhoneControlToolCall,
        val prompt: PhoneControlPrompt,
        val reply: CompletableDeferred<PhoneControlDecision> = CompletableDeferred(),
    )

    private val lock = Any()
    private var pending: Pending? = null

    suspend fun request(call: PhoneControlToolCall, prompt: PhoneControlPrompt): PhoneControlDecision {
        val current = synchronized(lock) {
            check(pending == null) { "已有手机控制授权在等待确认" }
            Pending(UUID.randomUUID().toString(), call, prompt).also { pending = it }
        }
        return try {
            changed(call.threadId)
            current.reply.await()
        } finally {
            synchronized(lock) { if (pending === current) pending = null }
            changed(call.threadId)
        }
    }

    fun read(threadId: String): JSONObject? = synchronized(lock) {
        val current = pending?.takeIf { it.call.threadId == threadId && it.reply.isActive }
            ?: return@synchronized null
        val request = JSONObject().put("threadId", threadId)
        when (val prompt = current.prompt) {
            PhoneControlPrompt.Adb -> request.put("type", "adb")
            is PhoneControlPrompt.Shizuku -> request.put("type", "shizuku")
                .put("product", if (prompt.product == PrivilegeSource.SUI) "sui" else "shizuku")
                .put("identity", if (prompt.identity == PrivilegeIdentity.ROOT) "root" else "shell")
        }
        JSONObject().put("requestId", current.id).put("request", request)
    }

    fun decide(threadId: String, requestId: String, decision: PhoneControlDecision): Boolean {
        val target = synchronized(lock) {
            pending?.takeIf { it.call.threadId == threadId && it.id == requestId }
        } ?: return false
        return target.reply.complete(decision)
    }

    fun observe(event: JSONObject) {
        val method = event.optString("method")
        val params = event.optJSONObject("params")
        val threadId = params?.optString("threadId")
        val turnId = params?.optJSONObject("turn")?.optString("id")
        val target = synchronized(lock) {
            pending?.takeIf {
                when (method) {
                    "turn/completed" -> it.call.threadId == threadId && it.call.turnId == turnId
                    "thread/closed" -> it.call.threadId == threadId
                    "host/appServerDisconnected" -> true
                    else -> false
                }
            }
        }
        target?.reply?.complete(PhoneControlDecision.DECLINE)
    }
}
