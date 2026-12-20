// 由 Codex app-server JSON Schema 生成，请勿手改。
package com.ririv.infinity.webui.protocol

import org.json.JSONObject

data class ThreadReadParams(
    val `threadId`: String,
    val `includeTurns`: Boolean? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("threadId", `threadId`)
        `includeTurns`?.let { put("includeTurns", it) }
    }
}
