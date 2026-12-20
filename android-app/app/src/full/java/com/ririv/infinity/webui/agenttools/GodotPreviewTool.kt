package com.ririv.infinity.webui.agenttools

import android.content.Context
import android.graphics.Bitmap
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.godotplayer.GodotLightExport
import com.ririv.infinity.godotplayer.GodotPlayer
import com.ririv.infinity.godotplayer.GodotPreviewResult
import com.ririv.infinity.godotplayer.GodotPreviewSource
import com.ririv.infinity.webui.protocol.ThreadReadParams
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal fun interface GodotExportCapability {
    suspend fun write(source: GodotPreviewSource, packageId: String, label: String, output: File): File
}

internal fun createGodotPreviewTool(
    context: Context,
    prepareDisplay: suspend (AgentViewportThreadId) -> Int,
    onTaskIcon: (AgentViewportThreadId, AndroidDisplayTaskId, Bitmap?) -> Unit,
    callJsonRpc: suspend (String) -> String,
): AndroidPlatformTools.Provider {
    val exportApk = godotExportCapability(context)
    return AndroidPlatformTools.Provider(
        specs = { godotSpecs(exportApk != null) },
        scope = AndroidPlatformTools.ExecutionScope.Local,
    ) { params ->
        val threadId = params.getString("threadId")
        val arguments = params.getJSONObject("arguments")
        val root = readThreadDirectory(threadId, callJsonRpc)
        val source = resolveGodotPreviewSource(root, arguments.getString("path"))
        when (val tool = params.getString("tool")) {
            "preview" -> {
                val owner = AgentViewportThreadId(threadId)
                val result = GodotPlayer.preview(context, source, onTaskIcon = {
                    onTaskIcon(owner, AndroidDisplayTaskId(it.displayId, it.taskId), it.icon)
                }) { prepareDisplay(owner) }
                when (result) {
                    is GodotPreviewResult.Started -> toolResult(true, "Godot 已在当前会话的 Android 副屏进入主循环。", result.log)
                    is GodotPreviewResult.Failed -> toolResult(false, result.reason, result.log)
                }
            }
            "export" -> {
                val output = resolveGodotWorkspacePath(root, arguments.getString("output"))
                val format = arguments.getString("format")
                val apkArguments = arguments.has("package_id") || arguments.has("label")
                require(format == "apk" || !apkArguments) { "包名和桌面名称只用于 APK 导出" }
                val file = when (format) {
                    "apk" -> requireNotNull(exportApk) { "此版本不提供 Godot APK 导出" }
                        .write(source, arguments.getString("package_id"), arguments.getString("label"), output)
                    "web" -> GodotLightExport.write(source, output, GodotLightExport.Format.Web(context.assets::open))
                    "pck" -> GodotLightExport.write(source, output, GodotLightExport.Format.Pack)
                    "source" -> GodotLightExport.write(source, output, GodotLightExport.Format.Source)
                    else -> error("不支持的 Godot 导出格式：$format")
                }
                toolResult(true, JSONObject().put("format", format).put("output", file.absolutePath).toString())
            }
            else -> error("未注册的 Godot 工具：$tool")
        }
    }
}

private fun toolResult(success: Boolean, vararg messages: String): JSONObject =
    JSONObject().put("success", success).put(
        "contentItems",
        JSONArray().put(JSONObject().put("type", "inputText").put(
            "text", messages.filter(String::isNotBlank).joinToString("\n\n"),
        )),
    )

internal fun resolveGodotPreviewSource(workspace: File, path: String): GodotPreviewSource {
    val target = resolveGodotWorkspacePath(workspace, path)
    return when {
        target.isDirectory -> {
            require(target.resolve("project.godot").isFile) { "项目目录缺少 project.godot" }
            GodotPreviewSource.Project(target)
        }
        target.isFile && target.extension.equals("pck", ignoreCase = true) -> GodotPreviewSource.Pack(target)
        else -> throw IllegalArgumentException("请选择包含 project.godot 的目录或有效的 .pck 文件")
    }
}

private fun resolveGodotWorkspacePath(workspace: File, path: String): File {
    require(path.isNotBlank()) { "请指定当前工作目录中的路径" }
    val root = workspace.canonicalFile.toPath()
    val target = root.resolve(path).toFile().canonicalFile
    require(target.toPath().startsWith(root)) { "Godot 路径必须位于当前会话的工作目录内" }
    return target
}

private suspend fun readThreadDirectory(threadId: String, callJsonRpc: suspend (String) -> String): File {
    val id = "godot-thread:${UUID.randomUUID()}"
    val request = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "thread/read")
        .put("params", ThreadReadParams(threadId, includeTurns = false).toJson())
    val response = JSONObject(callJsonRpc(request.toString()))
    check(response.opt("id") == id) { "读取 Godot 工作目录时收到不同的请求编号" }
    response.optJSONObject("error")?.let { throw IllegalArgumentException(it.getString("message")) }
    val thread = response.getJSONObject("result").getJSONObject("thread")
    check(thread.getString("id") == threadId) { "Godot 工具收到不同的会话" }
    return File(thread.getString("cwd")).also {
        require(it.isAbsolute && it.isDirectory) { "当前会话没有可访问的本机工作目录" }
    }
}

private fun godotSpecs(exportAvailable: Boolean): JSONArray {
    val pathDescription = "当前会话工作目录中的 Godot 项目目录或 .pck 路径。项目在工作目录根部时用 '.'。"
    val tools = JSONArray().put(godotTool(
        "preview",
        "在 Android 副屏启动或重启 Godot 预览，返回启动结果和日志。需要已授权并连接 Android 副屏后端。源码目录须已有 project.godot 和主场景。",
        mapOf("path" to pathDescription),
    ))
    val formats = buildList { if (exportAvailable) add("apk"); addAll(listOf("web", "pck", "source")) }
    val exportArguments = buildMap {
        put("path", "工作目录中的 Godot 源码目录；web 也接受已有的 Web 兼容 .pck，apk 也接受已有的 Android 兼容 .pck。")
        put("output", "工作目录下的新输出路径。web 和 source 使用 .zip，pck 使用 .pck，apk 使用 .apk。")
        put("format", "apk：独立签名 APK；web：带单线程 WASM 引擎的可部署网站 ZIP；pck：不带引擎的运行资源包；source：可编辑的源码 ZIP。")
        if (exportAvailable) {
            put("package_id", "仅 apk 必填：Android 包名，例如 com.example.mygame。")
            put("label", "仅 apk 必填：游戏在 Android 桌面显示的名称。")
        }
    }
    val export = godotTool(
        "export",
        "在本机导出 Godot 项目，不覆盖现有文件。运行产物需要项目已经可被目标运行时加载，本工具不导入素材。Web 项目使用 Compatibility 渲染器。",
        exportArguments,
        required = listOf("path", "output", "format"),
    )
    export.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("format")
        .put("enum", JSONArray(formats))
    tools.put(export)
    return JSONArray().put(JSONObject()
        .put("type", "namespace")
        .put("name", "godot")
        .put("description", "在本机预览或导出工作目录里的 Godot 项目。")
        .put("tools", tools))
}

private fun godotTool(
    name: String,
    description: String,
    arguments: Map<String, String>,
    required: List<String> = arguments.keys.toList(),
): JSONObject {
    val properties = JSONObject()
    for ((key, help) in arguments) {
        properties.put(key, JSONObject().put("type", "string").put("description", help))
    }
    return JSONObject()
        .put("type", "function")
        .put("name", name)
        .put("description", description)
        .put("inputSchema", JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(required))
            .put("additionalProperties", false))
}
