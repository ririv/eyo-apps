package com.ririv.infinity.webui

import com.ririv.infinity.floatingchat.FloatingConversation
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** 网页与系统悬浮窗共享当前会话，但浮窗显示偏好独立。 */
internal class FloatingAssistantRpc(private val controller: ProcessFloatingAssistant) {
    suspend fun handle(method: String, params: JSONObject?, id: Any?): String? {
        if (method != "i-platform/floatingAssistant") return null
        return try {
            requireNotNull(params) { "缺少悬浮助手参数" }
            when (params.getString("action")) {
                "readConversation" -> return createResponse(id, selection(controller.readConversation()))
                "selectConversation" -> return createResponse(id, selection(controller.selectFromWeb(
                    FloatingConversation.parse(params.getJSONObject("conversation")),
                )))
                "state" -> Unit
                "restore" -> controller.restore()
                "enable" -> controller.enable()
                "disable" -> controller.disable()
                else -> throw IllegalArgumentException("未知悬浮助手操作")
            }
            createResponse(id, controller.availability())
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalArgumentException) {
            createErrorResponse(id, -32602, error.message ?: "悬浮助手参数无效")
        } catch (error: Exception) {
            createErrorResponse(id, -32000, error.message ?: "悬浮助手操作失败")
        }
    }

    companion object {
        fun selection(snapshot: DisplayedConversation.Snapshot): JSONObject = JSONObject()
            .put("revision", snapshot.revision)
            .put("conversation", when (val conversation = snapshot.conversation) {
                FloatingConversation.Unselected -> JSONObject().put("type", "unselected")
                is FloatingConversation.Thread -> JSONObject().put("type", "thread").put("threadId", conversation.id)
            })

        fun notification(params: JSONObject): String = JSONObject().put("jsonrpc", "2.0")
            .put("method", "host/phoneFloating").put("params", params).toString()
    }
}
