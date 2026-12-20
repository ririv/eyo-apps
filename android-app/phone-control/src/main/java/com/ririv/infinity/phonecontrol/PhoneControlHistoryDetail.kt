package com.ririv.infinity.phonecontrol

import org.json.JSONObject

internal sealed interface PhoneControlHistoryDetail {
    data class Point(val x: Float, val y: Float)
    data class Tap(val point: Point) : PhoneControlHistoryDetail
    data class LongPress(val point: Point, val durationMs: Int) : PhoneControlHistoryDetail
    data class Swipe(val from: Point, val to: Point, val durationMs: Int) : PhoneControlHistoryDetail
    data class Key(val code: Int) : PhoneControlHistoryDetail
    data class Shell(val command: String) : PhoneControlHistoryDetail
    data class App(val component: String) : PhoneControlHistoryDetail
}

internal fun PhoneControlHistoryDetail.toJson(): JSONObject {
    fun point(value: PhoneControlHistoryDetail.Point) = JSONObject()
        .put("x", value.x.toDouble()).put("y", value.y.toDouble())
    return JSONObject().apply {
        when (val detail = this@toJson) {
            is PhoneControlHistoryDetail.Tap -> put("type", "tap").put("point", point(detail.point))
            is PhoneControlHistoryDetail.LongPress -> put("type", "longPress")
                .put("point", point(detail.point)).put("durationMs", detail.durationMs)
            is PhoneControlHistoryDetail.Swipe -> put("type", "swipe")
                .put("from", point(detail.from)).put("to", point(detail.to)).put("durationMs", detail.durationMs)
            is PhoneControlHistoryDetail.Key -> put("type", "key").put("code", detail.code)
            is PhoneControlHistoryDetail.Shell -> put("type", "shell").put("command", detail.command)
            is PhoneControlHistoryDetail.App -> put("type", "app").put("component", detail.component)
        }
    }
}

internal fun decodePhoneControlHistoryDetail(json: JSONObject): PhoneControlHistoryDetail {
    fun point(key: String) = json.getJSONObject(key).let {
        PhoneControlHistoryDetail.Point(it.getDouble("x").toFloat(), it.getDouble("y").toFloat())
    }
    return when (json.getString("type")) {
        "tap" -> PhoneControlHistoryDetail.Tap(point("point"))
        "longPress" -> PhoneControlHistoryDetail.LongPress(point("point"), json.getInt("durationMs"))
        "swipe" -> PhoneControlHistoryDetail.Swipe(point("from"), point("to"), json.getInt("durationMs"))
        "key" -> PhoneControlHistoryDetail.Key(json.getInt("code"))
        "shell" -> PhoneControlHistoryDetail.Shell(json.getString("command"))
        "app" -> PhoneControlHistoryDetail.App(json.getString("component"))
        else -> error("未知的手机操控记录详情类型")
    }
}
