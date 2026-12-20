package com.ririv.infinity.webui.agenttools

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import uniffi.infinity_app_host.EmbeddedCommandObservation
import uniffi.infinity_app_host.PlatformToolCallback
import uniffi.infinity_app_host.RpcBridgeException

/** 用同一份 Android 工具清单声明能力和选择执行端。 */
class AndroidPlatformTools(
    providers: List<Provider>,
) : PlatformToolCallback {
    enum class ExecutionScope(val wireName: String) { AnyEnvironment("anyEnvironment"), Local("local") }

    data class Provider(
        val specs: () -> JSONArray,
        val scope: ExecutionScope,
        val execute: suspend (JSONObject) -> JSONObject,
    )

    private data class ToolKey(val namespace: String?, val name: String) {
        override fun toString(): String = if (namespace == null) name else "$namespace.$name"
    }

    private data class Registry(
        val catalog: JSONArray,
        val handlers: Map<ToolKey, suspend (JSONObject) -> JSONObject>,
    )

    private val registry: Registry by lazy {
        val catalog = JSONArray()
        val namespaces = mutableSetOf<String>()
        val handlers = mutableMapOf<ToolKey, suspend (JSONObject) -> JSONObject>()

        fun register(spec: JSONObject, namespace: String?, handler: suspend (JSONObject) -> JSONObject) {
            check(spec.getString("type") == "function") { "Android 工具类型必须是 function" }
            val key = ToolKey(namespace, spec.getString("name"))
            check(key.name.isNotBlank() && key !in handlers) { "Android 工具名称无效或重复：$key" }
            handlers[key] = handler
        }

        for (provider in providers) {
            val published = provider.specs()
            val handler = provider.execute
            catalog.put(JSONObject().put("scope", provider.scope.wireName).put("tools", published))
            for (index in 0 until published.length()) {
                val spec = published.getJSONObject(index)
                when (val type = spec.getString("type")) {
                    "function" -> register(spec, null, handler)
                    "namespace" -> {
                        val namespace = spec.getString("name")
                        check(namespace.isNotBlank() && namespaces.add(namespace)) {
                            "Android 工具命名空间无效或重复：$namespace"
                        }
                        val tools = spec.getJSONArray("tools")
                        for (toolIndex in 0 until tools.length()) {
                            register(tools.getJSONObject(toolIndex), namespace, handler)
                        }
                    }
                    else -> error("未知的 Android 工具规格：$type")
                }
            }
        }
        Registry(catalog, handlers)
    }

    fun catalogJson(): String = registry.catalog.toString()

    // Android 使用宿主的进程执行器；嵌入式命令回调不接管 Android 的执行环境。
    override suspend fun executeCommand(
        command: String,
        cwd: String,
        timeoutMs: ULong?,
        observation: EmbeddedCommandObservation,
    ): String = throw RpcBridgeException.Internal("Android 不支持嵌入式命令回调")

    override suspend fun execute(requestJson: String): String = try {
        execute(JSONObject(requestJson)).toString()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        JSONObject().put("success", false).put(
            "contentItems", JSONArray().put(JSONObject()
                .put("type", "inputText").put("text", error.message ?: "Android 工具执行失败")),
        ).toString()
    }

    internal suspend fun execute(params: JSONObject): JSONObject {
        val key = toolKey(params)
        val handler = requireNotNull(registry.handlers[key]) { "未注册的 Android 工具：$key" }
        return handler(params)
    }

    private fun toolKey(params: JSONObject): ToolKey {
        // null 是顶层工具的地址，只匹配顶层注册项，不能改派到有命名空间的同名工具。
        val namespace = when (val raw = params.opt("namespace")) {
            null, JSONObject.NULL -> null
            is String -> raw.also { require(it.isNotBlank()) { "工具命名空间不能是空字符串" } }
            else -> throw IllegalArgumentException("工具命名空间必须是字符串或 null")
        }
        val tool = params.opt("tool")
        require(tool is String && tool.isNotBlank()) { "工具名称必须是非空字符串" }

        return ToolKey(namespace, tool)
    }

}
