package com.ririv.infinity.webui.agenttools

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.infinity_app_host.EmbeddedCommandObservation
import uniffi.infinity_app_host.NoHandle
import uniffi.infinity_app_host.RpcBridgeException

class AndroidPlatformToolsTest {
    @Test
    fun `平台回调明确拒绝嵌入式命令`() = runTest {
        val registry = AndroidPlatformTools(emptyList())
        val result = runCatching {
            registry.executeCommand("echo probe", "/", null, EmbeddedCommandObservation(NoHandle))
        }
        assertEquals("Android 不支持嵌入式命令回调", (result.exceptionOrNull() as? RpcBridgeException.Internal)?.v1)
    }

    @Test
    fun `作用域随声明提供给宿主，同名工具只按命名空间分发`() = runTest {
        val calls = mutableListOf<String>()
        val registry = AndroidPlatformTools(listOf(
            provider("in_app_browser", "open", calls, AndroidPlatformTools.ExecutionScope.AnyEnvironment),
            provider("android_display", "open", calls, AndroidPlatformTools.ExecutionScope.Local),
        ))
        val catalog = JSONArray(registry.catalogJson())
        assertEquals("anyEnvironment", catalog.getJSONObject(0).getString("scope"))
        assertEquals("local", catalog.getJSONObject(1).getString("scope"))
        assertEquals("android_display", catalog.getJSONObject(1).getJSONArray("tools").getJSONObject(0).getString("name"))
        assertEquals("android_display", JSONObject(registry.execute(request("android_display", "open"))).getString("owner"))
        assertEquals("in_app_browser", JSONObject(registry.execute(request("in_app_browser", "open"))).getString("owner"))
        assertEquals(listOf("android_display.open", "in_app_browser.open"), calls)
    }

    @Test
    fun `未知工具通过平台回调返回失败，不调用同名工具`() = runTest {
        val calls = mutableListOf<String>()
        val registry = AndroidPlatformTools(listOf(
            provider("in_app_browser", "open", calls, AndroidPlatformTools.ExecutionScope.AnyEnvironment),
        ))
        val reply = JSONObject(registry.execute(request("unregistered", "open")))
        assertEquals(false, reply.getBoolean("success"))
        assertEquals("未注册的 Android 工具：unregistered.open",
            reply.getJSONArray("contentItems").getJSONObject(0).getString("text"))
        assertEquals(emptyList<String>(), calls)
    }

    private fun provider(namespace: String, tool: String, calls: MutableList<String>, scope: AndroidPlatformTools.ExecutionScope) =
        AndroidPlatformTools.Provider(
            specs = {
                JSONArray().put(JSONObject().put("type", "namespace").put("name", namespace)
                    .put("tools", JSONArray().put(JSONObject().put("type", "function").put("name", tool))))
            },
            scope = scope,
            execute = { params ->
                calls.add("$namespace.${params.getString("tool")}")
                JSONObject().put("owner", namespace)
            },
        )

    private fun request(namespace: String, tool: String) =
        JSONObject().put("namespace", namespace).put("tool", tool).toString()
}
