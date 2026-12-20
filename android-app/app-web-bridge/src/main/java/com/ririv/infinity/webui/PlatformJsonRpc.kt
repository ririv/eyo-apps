package com.ririv.infinity.webui

import org.json.JSONObject

fun requiredStringParam(params: JSONObject?, name: String): String? {
    val value = params?.opt(name) as? String ?: return null
    return value.takeIf(String::isNotBlank)
}

fun createResponse(id: Any?, result: Any = JSONObject()): String {
    if (id == null) return ""
    return JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("result", result)
        .toString()
}

fun createErrorResponse(id: Any?, code: Int, message: String): String {
    if (id == null) return ""
    return JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put(
            "error",
            JSONObject()
                .put("code", code)
                .put("message", message),
        )
        .toString()
}
