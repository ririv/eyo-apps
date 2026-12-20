package com.ririv.infinity.floatingchat

import org.json.JSONObject

/** 助手可以先启用而不绑定聊天；未选择不是一条占位或伪造的会话。 */
sealed interface FloatingConversation {
    data object Unselected : FloatingConversation
    data class Thread(val id: String) : FloatingConversation

    fun toJson(): JSONObject = when (this) {
        Unselected -> JSONObject().put("type", "unselected")
        is Thread -> JSONObject().put("type", "thread").put("threadId", id)
    }
    companion object {
        fun parse(value: JSONObject): FloatingConversation = when (value.getString("type")) {
            "unselected" -> Unselected
            "thread" -> Thread(value.getString("threadId").also { require(it.isNotBlank()) })
            else -> error("未知悬浮会话选择")
        }
    }
}
