package com.ririv.infinity.displaytools

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentDisplayWindowId
import com.ririv.infinity.guibridge.WaylandAgentInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import kotlin.time.Duration.Companion.milliseconds

/** Exposes the Android-owned secondary display without coupling it to an execution provider. */
class DisplayDynamicToolBridge(
    private val agentViewportViewModel: AgentViewportViewModel,
    private val remoteWaylandOpen: ((AgentViewportThreadId, JSONObject) -> Unit)? = null,
    private val remoteWaylandStatus: ((AgentViewportThreadId) -> JSONObject?)? = null,
    private val bindingTimeoutMillis: Long = 5_000,
) {
    data class ExecutionResult(
        val threadId: AgentViewportThreadId,
        val response: JSONObject,
    )

    fun dynamicTools(): JSONArray {
        val namespace = JSONObject()
            .put("type", "namespace")
            .put("name", NAMESPACE)
            .put(
                "description",
                "控制当前会话的 Wayland 图形副屏，支持原生 Wayland 程序和经 Xwayland 接入的 X11 程序，不操作 Android App 副屏。",
            )
            .put(
                "tools",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "function")
                            .put("name", OPEN_TOOL)
                            .put("description", OPEN_DESCRIPTION)
                            .put(
                                "inputSchema",
                                JSONObject()
                                    .put("type", "object")
                                    .put(
                                        "properties",
                                        JSONObject().put(
                                            "title",
                                            JSONObject()
                                                .put("type", "string")
                                                .put("description", "副屏标题"),
                                        ),
                                    )
                                    .put("additionalProperties", false),
                            ),
                    )
                    .put(
                        JSONObject()
                            .put("type", "function")
                            .put("name", TOUCH_TOOL)
                            .put(
                                "description",
                                "直接操作当前会话的 Wayland 副屏，不经过 WebView 或 Android 屏幕触摸。坐标使用 0 到 1 的归一化值。",
                            )
                            .put(
                                "inputSchema",
                                JSONObject()
                                    .put("type", "object")
                                    .put(
                                        "properties",
                                        JSONObject()
                                            .put(
                                                "action",
                                                JSONObject()
                                                    .put("type", "string")
                                                    .put("enum", JSONArray().put("tap").put("scroll")),
                                            )
                                            .put("x", JSONObject().put("type", "number"))
                                            .put("y", JSONObject().put("type", "number"))
                                            .put("deltaX", JSONObject().put("type", "number"))
                                            .put("deltaY", JSONObject().put("type", "number")),
                                    )
                                    .put("required", JSONArray().put("action").put("x").put("y"))
                                    .put("additionalProperties", false),
                            ),
                    )
                    .put(
                        JSONObject()
                            .put("type", "function")
                            .put("name", WINDOWS_TOOL)
                            .put(
                                "description",
                                "列出当前会话 Wayland 副屏内可枚举的 X11 窗口，返回稳定的 windowId、标题、进程和焦点状态。不包含原生 Wayland 窗口、Android App 或浏览器。若存在远端 Wayland 转发，也返回其运行或结束状态。",
                            )
                            .put(
                                "inputSchema",
                                JSONObject()
                                    .put("type", "object")
                                    .put("properties", JSONObject())
                                    .put("additionalProperties", false),
                            ),
                    )
                    .also {
                        it.put(remoteTool())
                        it.put(focusTool())
                    },
            )
        val tools = JSONArray().put(namespace)
        return tools
    }

    suspend fun execute(params: JSONObject): ExecutionResult {
        require(params.optString("namespace") == NAMESPACE) { "不支持的动态工具命名空间" }
        val tool = params.getString("tool")
        val threadId = AgentViewportThreadId(params.getString("threadId"))
        val arguments = params.getJSONObject("arguments")
        when (tool) {
            OPEN_TOOL -> {
                val title = arguments.optString("title").takeIf(String::isNotBlank) ?: "Linux 桌面"
                // Compose 要在主线程挂载副屏；这里等待绑定，但不能占住主线程。
                runInterruptible(Dispatchers.IO) {
                    agentViewportViewModel.openWaylandForTool(threadId, title, bindingTimeoutMillis)
                }
            }
            REMOTE_OPEN_TOOL -> {
                val open = requireNotNull(remoteWaylandOpen) {
                    "当前构建没有可用的远端 Wayland Provider；请使用本机或已连接的执行环境"
                }
                open(threadId, arguments)
            }
            TOUCH_TOOL -> agentViewportViewModel.dispatchWaylandInput(
                threadId,
                parseInput(arguments),
            )
            WINDOWS_TOOL -> Unit
            FOCUS_TOOL -> require(
                agentViewportViewModel.selectDisplayWindow(
                    threadId,
                    AgentDisplayWindowId.X11(arguments.getLong("windowId")),
                ),
            ) { "X11 窗口不存在或无法获取焦点" }
            else -> error("不支持的 $NAMESPACE 工具: $tool")
        }
        val response = JSONObject().put("success", true)
        if (tool == WINDOWS_TOOL) {
            // 窗口事件通道是异步建立的；图形程序刚启动时第一帧快照可能尚未到达。
            // 在同一工具调用内短暂等待，避免把“尚未收到快照”误报成“没有窗口”。
            val windows = waitForWindows(threadId)
            val focusedWindowId = agentViewportViewModel.focusedDisplayWindow(threadId)
            response.put(
                "windows",
                JSONArray().also { array ->
                    windows.forEach { window ->
                        val x11Id = window.id as? AgentDisplayWindowId.X11 ?: return@forEach
                        array.put(
                            JSONObject()
                                .put("kind", "x11")
                                .put("windowId", x11Id.value)
                                .put("title", window.title)
                                .put("platformPid", window.process.platformPid)
                                .put("focused", window.id == focusedWindowId),
                        )
                    }
                },
            )
            remoteWaylandStatus?.invoke(threadId)?.let { response.put("remoteWayland", it) }
        }
        val resultText = when (tool) {
            OPEN_TOOL -> OPEN_RESULT_TEXT
            REMOTE_OPEN_TOOL -> REMOTE_OPEN_RESULT_TEXT
            WINDOWS_TOOL -> "当前图形窗口：${response.getJSONArray("windows")}" +
                (response.optJSONObject("remoteWayland")?.let { "；远端图形会话：$it" } ?: "")
            FOCUS_TOOL -> "已将 X11 窗口 ${arguments.getLong("windowId")} 设为前台。"
            else -> TOUCH_RESULT_TEXT
        }
        return ExecutionResult(
            threadId = threadId,
            response = response
                .put(
                    "contentItems",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "inputText")
                            .put(
                                "text",
                                resultText,
                            ),
                    ),
                ),
        )
    }

    private fun waitForWindows(threadId: AgentViewportThreadId) = run {
        repeat(WINDOW_SNAPSHOT_RETRIES) {
            val windows = agentViewportViewModel.displayWindows(threadId)
            if (windows.isNotEmpty()) return@run windows
            Thread.sleep(WINDOW_SNAPSHOT_INTERVAL.milliseconds.inWholeMilliseconds)
        }
        agentViewportViewModel.displayWindows(threadId)
    }

    private fun focusTool(): JSONObject = JSONObject()
        .put("type", "function")
        .put("name", FOCUS_TOOL)
        .put("description", "将 $NAMESPACE.windows 返回的指定 X11 窗口设为前台并转移输入焦点。")
        .put(
            "inputSchema",
            JSONObject()
                .put("type", "object")
                .put("properties", JSONObject().put("windowId", JSONObject().put("type", "integer")))
                .put("required", JSONArray().put("windowId"))
                .put("additionalProperties", false),
        )

    private fun remoteTool(): JSONObject = JSONObject()
        .put("type", "function")
        .put("name", REMOTE_OPEN_TOOL)
        .put(
            "description",
            "通过当前可用的本机 Wayland 转发后端，把远端 Linux Wayland 图形程序转发到当前副屏。仅在用户明确要求远端图形时使用；远端必须已有 waypipe server 和 SSH 认证配置。Termux 只是 Android 上的一种本机后端，不是远端环境。",
        )
        .put(
            "inputSchema",
            JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("host", JSONObject().put("type", "string"))
                    .put("user", JSONObject().put("type", "string"))
                    .put("port", JSONObject().put("type", "integer"))
                    .put("authentication", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject()
                            .put("type", JSONObject().put("type", "string").put("enum", JSONArray().put("password").put("privateKeyFile")))
                            .put("password", JSONObject().put("type", "string"))
                            .put("path", JSONObject().put("type", "string"))
                            .put("passphrase", JSONObject().put("type", "string")))
                        .put("required", JSONArray().put("type")))
                    .put("hostKeyVerification", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject()
                            .put("type", JSONObject().put("type", "string").put("enum", JSONArray().put("sha256Fingerprint").put("knownHostsFile")))
                            .put("fingerprint", JSONObject().put("type", "string"))
                            .put("path", JSONObject().put("type", "string")))
                        .put("required", JSONArray().put("type")))
                    .put("command", JSONObject().put("type", "array").put(
                        "items", JSONObject().put("type", "string"),
                    )),
                )
                .put("required", JSONArray().put("host").put("user").put("authentication").put("hostKeyVerification").put("command"))
                .put("additionalProperties", false),
        )

    private fun parseInput(arguments: JSONObject): WaylandAgentInput {
        val action = arguments.getString("action")
        val x = arguments.getDouble("x").toFloat()
        val y = arguments.getDouble("y").toFloat()
        require(x in 0f..1f && y in 0f..1f) { "Wayland 副屏坐标必须位于 0 到 1" }
        return when (action) {
            "tap" -> WaylandAgentInput.Tap(x, y)
            "scroll" -> WaylandAgentInput.Scroll(
                x = x,
                y = y,
                deltaX = arguments.optDouble("deltaX", 0.0).toFloat(),
                deltaY = arguments.optDouble("deltaY", 0.0).toFloat(),
            ).also { require(it.deltaX != 0f || it.deltaY != 0f) { "滚动量不能为零" } }
            else -> error("不支持的 Wayland 输入动作: $action")
        }
    }

    companion object {
        const val NAMESPACE = "wayland_display"
        private const val OPEN_TOOL = "open"
        private const val REMOTE_OPEN_TOOL = "remote_open"
        private const val TOUCH_TOOL = "touch"
        private const val WINDOWS_TOOL = "windows"
        private const val FOCUS_TOOL = "focus"
        private const val WINDOW_SNAPSHOT_RETRIES = 10
        private const val WINDOW_SNAPSHOT_INTERVAL = 200L
        internal const val OPEN_DESCRIPTION =
            "打开当前会话的 Linux Wayland/X11 图形副屏，不是 Android App 副屏；Android App 使用 android_display.open，调用本工具会切换会话当前副屏类型。在支持图形副屏的执行环境中，宿主会自动为后续命令提供图形环境，并通过窗口事件维护显示状态；直接运行图形程序即可，无需设置或硬编码 DISPLAY。图形启动命令成功后即可结束，除非命令失败或用户明确反馈窗口未显示，否则不要再使用 xprop、wmctrl、截图工具或日志探测重复验证。"
        internal const val OPEN_RESULT_TEXT =
            "Wayland 副屏通道已就绪。宿主会自动提供图形环境，并通过窗口事件维护后续窗口；图形启动命令成功后即可结束，无需设置 DISPLAY 或执行额外的窗口、截图与日志探测。"
        private const val REMOTE_OPEN_RESULT_TEXT =
            "远端 Wayland 图形会话已启动。远端程序通过 SSH/waypipe 连接当前副屏；无需手动设置 DISPLAY。"
        private const val TOUCH_RESULT_TEXT = "副屏输入已发送。"
    }
}
