package com.ririv.infinity.displaytools

import com.ririv.infinity.browserdriver.BrowserDynamicToolCall
import com.ririv.infinity.browserdriver.BrowserDynamicToolResult
import com.ririv.infinity.browserdriver.BrowserDynamicToolRuntime
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.browserdriver.DriverSessionTarget
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject

/** 将宿主的平台工具调用交给 Android browser-driver。 */
class BrowserDynamicToolBridge(
    openBrowserSession: (BrowserSessionId) -> Unit,
) {
    private val runtime = BrowserDynamicToolRuntime(openBrowserSession)

    fun bindBrowserSession(sessionId: BrowserSessionId, target: DriverSessionTarget): AutoCloseable {
        return runtime.bind(sessionId, target)
    }

    fun failBrowserStartup(sessionId: BrowserSessionId, message: String) =
        runtime.failOpening(sessionId, message)

    suspend fun execute(params: JSONObject): JSONObject {
        val call = BrowserDynamicToolCall(
            threadId = params.requiredString("threadId"),
            callId = params.requiredString("callId"),
            namespace = params.optString("namespace").takeIf(String::isNotBlank),
            tool = params.requiredString("tool"),
            argumentsJson = params.getJSONObject("arguments").toString(),
        )
        val deferred = CompletableDeferred<BrowserDynamicToolResult>()
        runtime.execute(call, deferred::complete)
        return when (val result = deferred.await()) {
            is BrowserDynamicToolResult.Completed -> JSONObject(result.responseJson)
            is BrowserDynamicToolResult.Failed -> failedResponse(result.message)
        }
    }

    fun closeAll() = runtime.closeAll()
}

private fun JSONObject.requiredString(name: String): String {
    return getString(name).also { require(it.isNotBlank()) { "$name 不能为空" } }
}

private fun failedResponse(message: String): JSONObject {
    return JSONObject()
        .put("success", false)
        .put(
            "contentItems",
            JSONArray().put(
                JSONObject()
                    .put("type", "inputText")
                    .put("text", message),
            ),
        )
}
