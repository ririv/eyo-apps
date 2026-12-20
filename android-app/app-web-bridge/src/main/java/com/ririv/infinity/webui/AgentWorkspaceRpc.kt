package com.ririv.infinity.webui

import com.ririv.infinity.agentviewport.AgentBrowserLoadingState
import com.ririv.infinity.agentviewport.AgentBrowserToolbarAppearance
import com.ririv.infinity.agentviewport.AgentBrowserToolbarLabels
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.agentviewport.AgentInputPolicy
import com.ririv.infinity.agentviewport.AgentInputRegion
import com.ririv.infinity.agentviewport.AgentPanelState
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentWebPresentation
import com.ririv.infinity.agentviewport.AgentWebSurface
import com.ririv.infinity.agentviewport.AgentWebTaskType
import com.ririv.infinity.agentviewport.webPresentation
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.WebViewPaneCommand
import org.json.JSONArray
import org.json.JSONObject

/** 集中处理 Web UI 对会话副屏的请求与宿主状态通知。 */
class AgentWorkspaceRpc(
    private val viewport: AgentViewportViewModel,
    private val postMessage: (String) -> Unit,
    private val captureSnapshot: suspend (AgentViewportThreadId) -> String?,
) {
    private data class Presentation(
        val mode: AgentWebPresentation,
        val threadIds: Set<AgentViewportThreadId>,
    )

    private var latestPresentation: Presentation? = null

    fun setPresentation(presentation: AgentWebPresentation, threadIds: Set<AgentViewportThreadId>) {
        val shown = Presentation(presentation, threadIds.toSet())
        if (latestPresentation == shown) return
        latestPresentation = shown
        postPresentation()
    }

    fun postPresentation() {
        // 附着时重发宿主实际呈现，而不是在窗口尚未放大完毕时穿透到目标状态。
        val shown = latestPresentation ?: viewport.state.value.let { Presentation(it.webPresentation, it.workspaces.keys) }
        val params = when (val presentation = shown.mode) {
            AgentWebPresentation.Full -> JSONObject()
                .put("threadId", JSONObject.NULL)
                .put("mode", "full")
                .put("surface", JSONObject.NULL)
            is AgentWebPresentation.Minimized -> JSONObject()
                .put("threadId", presentation.threadId.value)
                .put("mode", "minimized")
                .put("rearTaskType", presentation.rearTaskType?.let(::taskTypeName) ?: JSONObject.NULL)
                .put("task", JSONObject().put("title", presentation.task.title)
                    .put("type", taskTypeName(presentation.task.type)))
            is AgentWebPresentation.Windowed -> JSONObject()
                .put("mode", "windowed")
                .put("threadId", presentation.threadId.value)
                .put("panel", panelName(presentation.panel))
                .put("surface", surfaceJson(presentation.surface))
            is AgentWebPresentation.Workspace -> JSONObject()
                .put("threadId", presentation.threadId.value)
                .put("mode", panelName(presentation.panel))
                .put("surface", surfaceJson(presentation.surface))
        }
        params.put("workspaceThreadIds", JSONArray(shown.threadIds.map { it.value }))
        postMessage(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", "host/agentViewport")
                .put("params", params)
                .toString(),
        )
    }

    suspend fun handle(method: String, params: JSONObject?, id: Any?): String? {
        return when (method) {
        "i-platform/workspace/show" -> {
            val threadIdValue = requiredStringParam(params, "threadId")
                ?: return createErrorResponse(id, -32602, "missing threadId")
            val threadId = AgentViewportThreadId(threadIdValue)
            val type = requiredStringParam(params, "type")
            val title = requiredStringParam(params, "title") ?: "视口"
            when (type) {
                "browser" -> {
                    val url = requiredStringParam(params, "url")
                        ?: return createErrorResponse(id, -32602, "missing url")
                    val sessionId = requiredStringParam(params, "browserSessionId")
                        ?: return createErrorResponse(id, -32602, "missing browserSessionId")
                    viewport.openBrowser(threadId, BrowserSessionId(sessionId), url, title)
                }
                "wayland" -> viewport.openWayland(threadId, title)
                else -> return createErrorResponse(id, -32602, "unsupported workspace type")
            }
            createResponse(id)
        }
        "i-platform/workspace/layout/set" -> {
            val threadId = requiredStringParam(params, "threadId")?.let(::AgentViewportThreadId)
                ?: return createErrorResponse(id, -32602, "missing threadId")
            val changed = when (requiredStringParam(params, "layout")) {
                "windowed" -> viewport.setLayout(threadId, AgentViewportLayout.WINDOWED)
                "minimized" -> viewport.setLayout(threadId, AgentViewportLayout.MINIMIZED)
                "fullscreen" -> {
                    val panel = parsePanel(requiredStringParam(params, "panel"))
                        ?: return createErrorResponse(id, -32602, "unsupported panel state")
                    viewport.setLayout(threadId, AgentViewportLayout.FULLSCREEN, panel)
                }
                else -> return createErrorResponse(id, -32602, "unsupported workspace layout")
            }
            if (changed) createResponse(id) else createErrorResponse(id, -32004, "workspace not active")
        }
        "i-platform/workspace/panel/set" -> {
            val threadId = requiredStringParam(params, "threadId")
                ?: return createErrorResponse(id, -32602, "missing threadId")
            val panel = parsePanel(requiredStringParam(params, "panel"))
                ?: return createErrorResponse(id, -32602, "unsupported panel state")
            if (!viewport.setPanel(AgentViewportThreadId(threadId), panel)) {
                createErrorResponse(id, -32004, "workspace not found")
            } else {
                createResponse(id)
            }
        }
        "i-platform/workspace/viewport/snapshot" -> {
            val threadId = requiredStringParam(params, "threadId")
                ?: return createErrorResponse(id, -32602, "missing threadId")
            val dataUrl = captureSnapshot(AgentViewportThreadId(threadId))
                ?: return createErrorResponse(id, -32004, "workspace snapshot unavailable")
            createResponse(id, JSONObject().put("dataUrl", dataUrl))
        }
        "i-platform/workspace/input-regions/set" -> {
            val threadId = requiredStringParam(params, "threadId")
                ?: return createErrorResponse(id, -32602, "missing threadId")
            val policy = try {
                parseInputPolicy(params)
            } catch (error: Exception) {
                return createErrorResponse(id, -32602, error.message ?: "invalid input regions")
            }
            if (!viewport.setInputPolicy(AgentViewportThreadId(threadId), policy)) {
                createErrorResponse(id, -32004, "workspace not found")
            } else {
                createResponse(id)
            }
        }
        "i-platform/workspace/browser/toolbar/configure" -> {
            val value = requireNotNull(params) { "缺少浏览器工具栏配置" }
            val labels = value.getJSONObject("labels")
            viewport.configureBrowserToolbar(AgentBrowserToolbarAppearance(
                colors = ComposerPalette.parse(value.getJSONObject("colors")),
                labels = AgentBrowserToolbarLabels(
                    back = labels.getString("back"),
                    forward = labels.getString("forward"),
                    reload = labels.getString("reload"),
                    stop = labels.getString("stop"),
                    address = labels.getString("address"),
                    commandFailed = labels.getString("commandFailed"),
                ),
            ))
            createResponse(id)
        }
        "i-platform/workspace/browser/command" -> {
            val threadId = requiredStringParam(params, "threadId")
                ?: return createErrorResponse(id, -32602, "missing threadId")
            val command = when (requiredStringParam(params, "command")) {
                "back" -> WebViewPaneCommand.GoBack
                "forward" -> WebViewPaneCommand.GoForward
                "reload" -> WebViewPaneCommand.Reload
                "stop" -> WebViewPaneCommand.StopLoading
                "navigate" -> {
                    val address = requiredStringParam(params, "address")
                        ?: return createErrorResponse(id, -32602, "missing address")
                    WebViewPaneCommand.Navigate(address)
                }
                else -> return createErrorResponse(id, -32602, "unsupported browser command")
            }
            if (!viewport.executeBrowserCommand(AgentViewportThreadId(threadId), command)) {
                createErrorResponse(id, -32004, "browser workspace unavailable")
            } else {
                createResponse(id)
            }
        }
        "i-platform/workspace/thread/select" -> {
            if (params == null || !params.has("threadId")) {
                return createErrorResponse(id, -32602, "missing threadId")
            }
            val threadId = when (val value = params.opt("threadId")) {
                JSONObject.NULL -> null
                is String -> {
                    if (value.isBlank()) {
                        return createErrorResponse(id, -32602, "threadId cannot be blank")
                    }
                    AgentViewportThreadId(value)
                }
                else -> return createErrorResponse(id, -32602, "threadId must be a string or null")
            }
            viewport.selectThread(threadId)
            createResponse(id)
        }
        "i-platform/workspace/thread/remove" -> {
            val threadId = requiredStringParam(params, "threadId")
                ?: return createErrorResponse(id, -32602, "missing threadId")
            viewport.removeThread(AgentViewportThreadId(threadId))
            createResponse(id)
        }
        else -> null
        }
    }

    private fun taskTypeName(type: AgentWebTaskType): String = when (type) {
        AgentWebTaskType.ANDROID -> "android"
        AgentWebTaskType.BROWSER -> "browser"
        AgentWebTaskType.WAYLAND -> "wayland"
        AgentWebTaskType.VNC -> "vnc"
    }

    private fun panelName(panel: AgentPanelState): String = when (panel) {
        AgentPanelState.ICON -> "icon"
        AgentPanelState.COMPOSER -> "composer"
        AgentPanelState.CURRENT_TURN -> "currentTurn"
    }

    private fun parsePanel(name: String?): AgentPanelState? = when (name) {
        "icon" -> AgentPanelState.ICON
        "composer" -> AgentPanelState.COMPOSER
        "currentTurn" -> AgentPanelState.CURRENT_TURN
        else -> null
    }

    private fun surfaceJson(surface: AgentWebSurface): JSONObject = when (surface) {
        is AgentWebSurface.Android -> JSONObject()
            .put("type", "android")
            .put("title", surface.title)
        is AgentWebSurface.Browser -> JSONObject()
            .put("type", "browser")
            .put("title", surface.title)
            .put("url", surface.state.url)
            .put("canGoBack", surface.state.canGoBack)
            .put("canGoForward", surface.state.canGoForward)
            .put("loading", surface.state.loadingState == AgentBrowserLoadingState.LOADING)
        is AgentWebSurface.Vnc -> JSONObject()
            .put("type", "vnc")
            .put("title", surface.title)
        is AgentWebSurface.Wayland -> JSONObject()
            .put("type", "wayland")
            .put("title", surface.title)
    }

    private fun parseInputPolicy(params: JSONObject?): AgentInputPolicy {
        requireNotNull(params) { "missing params" }
        return when (requiredStringParam(params, "policy")) {
            "captureAll" -> AgentInputPolicy.CaptureAll
            "regions" -> {
                val values = requireNotNull(params.optJSONArray("regions")) { "missing regions" }
                require(values.length() <= 64) { "too many input regions" }
                AgentInputPolicy.Regions(
                    values = (0 until values.length()).map { index ->
                        val value = values.getJSONObject(index)
                        AgentInputRegion(
                            left = value.getDouble("left").toFloat(),
                            top = value.getDouble("top").toFloat(),
                            right = value.getDouble("right").toFloat(),
                            bottom = value.getDouble("bottom").toFloat(),
                        )
                    },
                )
            }
            else -> error("unsupported input policy")
        }
    }
}
