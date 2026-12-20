package com.ririv.infinity.webui

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import uniffi.infinity_app_host.CodexEngine

/** 只消费 Rust 发给 Android 的连接请求，不经过网页端口。 */
internal class NativeExecutionConnector(
    private val scope: CoroutineScope,
    private val readyEngine: suspend () -> CodexEngine,
    private val access: () -> AppExecutionProviderAccess,
) {
    fun accept(event: JSONObject): Boolean {
        if (event.optString("method") != "host/nativeExecutionProviderConnect") return false
        val params = event.optJSONObject("params") ?: return true
        val requestId = params.optString("requestId").takeIf(String::isNotBlank) ?: return true
        val providerId = params.optString("providerId").takeIf(String::isNotBlank) ?: return true
        scope.launch(Dispatchers.IO) {
            try {
                val engine = readyEngine()
                if (!engine.send(requestId, "claim").getBoolean("claimed")) return@launch
                val result = try {
                    access().connect(providerId, ProviderConnection.ON_DEMAND)
                    JSONObject().put("type", "connected")
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "native provider connect failed type=${error.javaClass.simpleName}")
                    JSONObject().put("type", "failed").put("reason", "Android 无法连接所选执行环境")
                }
                engine.send(requestId, result.getString("type"), result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "native provider reply failed type=${error.javaClass.simpleName}")
            }
        }
        return true
    }

    private suspend fun CodexEngine.send(
        requestId: String,
        type: String,
        params: JSONObject = JSONObject(),
    ): JSONObject {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", "native-provider-$type-$requestId")
            .put("method", RPC_METHOD)
            .put("params", params.put("type", type).put("requestId", requestId))
        return JSONObject(callJsonrpc(payload.toString())).getJSONObject("result")
    }

    companion object {
        const val RPC_METHOD = "ext/executionEnvironment/nativeConnect"
        private const val TAG = "NativeExecutionConnector"
    }
}
