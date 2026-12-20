package com.ririv.infinity.webui

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal class WaylandInputRpc(private val preferences: WaylandInputPreferences) {
    suspend fun handle(method: String, params: JSONObject?, id: Any?): String? {
        if (method != "i-platform/wayland/inputMode") return null
        return try {
            val mode = when (params?.opt("action")) {
                "read" -> preferences.read()
                "set" -> preferences.select(parseWaylandInputMode(
                    requireNotNull(params.opt("mode") as? String) { "缺少 Wayland 输入模式" },
                ))
                else -> throw IllegalArgumentException("未知的 Wayland 输入设置操作")
            }
            createResponse(id, JSONObject().put("mode", mode.waylandInputWireValue))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (invalid: IllegalArgumentException) {
            createErrorResponse(id, -32602, requireNotNull(invalid.message))
        } catch (error: IllegalStateException) {
            createErrorResponse(id, -32000, "无法保存 Wayland 输入模式")
        }
    }
}
