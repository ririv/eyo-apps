package com.ririv.infinity.displaytools

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentVncAuthentication
import com.ririv.infinity.agentviewport.AgentVncButton
import com.ririv.infinity.agentviewport.AgentVncGeometry
import com.ririv.infinity.agentviewport.AgentVncInput
import com.ririv.infinity.agentviewport.AgentVncPoint
import com.ririv.infinity.agentviewport.AgentVncStatus
import com.ririv.infinity.agentviewport.AgentVncRoute
import com.ririv.infinity.agentviewport.AgentVncTarget
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/** Routes VNC tools to the approved desktop owned by the calling conversation. */
class VncDisplayToolBridge(
    private val requestConnection: suspend (AgentViewportThreadId, AgentVncTarget) -> AgentVncStatus,
    private val connectionStatus: suspend (AgentViewportThreadId) -> AgentVncStatus,
    private val capture: suspend (AgentViewportThreadId) -> Frame,
    private val sendInput: suspend (AgentViewportThreadId, AgentVncInput) -> Unit,
    private val closeConnection: suspend (AgentViewportThreadId) -> Unit,
) {
    data class Frame(val geometry: AgentVncGeometry, val dataUrl: String)

    private sealed interface Observation {
        class Capturing : Observation
        data class Captured(val geometryId: String) : Observation
    }

    private val observations = ConcurrentHashMap<AgentViewportThreadId, Observation>()

    fun dynamicTools(): JSONArray = vncDisplayTools()

    suspend fun execute(params: JSONObject): JSONObject {
        require(params.getString("namespace") == NAMESPACE) { "VNC 工具命名空间错误" }
        val threadId = AgentViewportThreadId(params.getString("threadId"))
        val args = params.optJSONObject("arguments")
            ?: throw IllegalArgumentException("VNC 工具参数必须是对象")
        return when (params.getString("tool")) {
            "connect" -> {
                val target = parseTarget(args)
                observations.remove(threadId)
                response(requestConnection(threadId, target).toToolState())
            }
            "status" -> {
                args.requireOnly()
                response(connectionStatus(threadId).toToolState())
            }
            "screenshot" -> {
                args.requireOnly()
                screenshot(threadId)
            }
            "input" -> {
                args.requireOnly("operation")
                val operation = args.optJSONObject("operation")
                    ?: throw IllegalArgumentException("operation 必须是 VNC 输入对象")
                val input = parseInput(operation) { requireObservation(threadId, operation) }
                sendInput(threadId, input)
                response(JSONObject().put("result", "VNC 输入已发送"))
            }
            "disconnect" -> {
                args.requireOnly()
                observations.remove(threadId)
                closeConnection(threadId)
                response(JSONObject().put("state", "notRequested"))
            }
            else -> error("不支持的 VNC 工具")
        }
    }

    private suspend fun screenshot(threadId: AgentViewportThreadId): JSONObject {
        val token = Observation.Capturing()
        observations[threadId] = token
        val frame = try {
            capture(threadId).also {
                // 截图可能在编码期间跨过重连、断开或下一次截图，过期结果不能成为操作依据。
                check(observations.replace(threadId, token, Observation.Captured(it.geometry.id))) {
                    "VNC 截图已失效，请重新截图"
                }
            }
        } finally {
            observations.remove(threadId, token)
        }
        return response(
            JSONObject().put("geometryId", frame.geometry.id).put("width", frame.geometry.width)
                .put("height", frame.geometry.height).put("coordinateSpace", "normalizedContent"),
            frame.dataUrl,
        )
    }

    private fun requireObservation(threadId: AgentViewportThreadId, args: JSONObject): String {
        val id = args.nonEmptyString("geometryId")
        val latest = observations[threadId]
        require(latest is Observation.Captured && latest.geometryId == id) {
            "请先对本会话 VNC 桌面截图，并使用其 geometryId"
        }
        return id
    }

    private fun AgentVncStatus.toToolState(): JSONObject = when (this) {
        AgentVncStatus.NotRequested -> JSONObject().put("state", "notRequested")
        AgentVncStatus.AwaitingApproval -> JSONObject().put("state", "awaitingApproval")
            .put("message", "请让用户在应用的远程桌面卡片确认连接并输入认证信息，不要在聊天里索要凭据；确认后调用 status")
        AgentVncStatus.Connecting -> JSONObject().put("state", "connecting")
        is AgentVncStatus.Connected -> JSONObject().put("state", "connected")
            .put("width", geometry.width).put("height", geometry.height)
        is AgentVncStatus.Failed -> JSONObject().put("state", "failed")
            .put("message", "VNC 连接失败；请在应用的远程桌面卡片查看错误")
    }

    private fun response(message: JSONObject, imageUrl: String? = null): JSONObject {
        val content = JSONArray().put(JSONObject().put("type", "inputText").put("text", message.toString()))
        imageUrl?.let { content.put(JSONObject().put("type", "inputImage").put("imageUrl", it)) }
        return JSONObject().put("success", true).put("contentItems", content)
    }

    companion object { const val NAMESPACE = "vnc_display" }
}

private fun parseTarget(args: JSONObject): AgentVncTarget {
    args.requireOnly("host", "port", "auth", "sshEnvironmentId")
    val host = args.nonEmptyString("host")
    val port = args.integer("port")
    require(port in 1..65535) { "port 必须在 1 到 65535 之间" }
    val auth = when (if (args.has("auth")) args.nonEmptyString("auth") else "auto") {
        "auto" -> AgentVncAuthentication.AUTO
        "macAccount" -> AgentVncAuthentication.MAC_ACCOUNT
        "vncPassword" -> AgentVncAuthentication.VNC_PASSWORD
        else -> error("VNC 认证方式无效")
    }
    val route = if (args.has("sshEnvironmentId")) AgentVncRoute.Ssh(args.nonEmptyString("sshEnvironmentId"))
        else AgentVncRoute.Direct
    return AgentVncTarget(host, port, auth, route)
}

private inline fun parseInput(args: JSONObject, geometryId: () -> String): AgentVncInput =
    when (args.nonEmptyString("action")) {
        "tap" -> {
            args.requireOnly("action", "geometryId", "x", "y", "button")
            val button = when (args.nonEmptyString("button")) {
                "left" -> AgentVncButton.LEFT
                "right" -> AgentVncButton.RIGHT
                "middle" -> AgentVncButton.MIDDLE
                else -> error("鼠标按键无效")
            }
            AgentVncInput.Tap(geometryId(), args.point("x", "y"), button)
        }
        "drag" -> {
            args.requireOnly("action", "geometryId", "x", "y", "toX", "toY", "durationMs")
            val duration = args.integer("durationMs")
            require(duration > 0) { "durationMs 必须为正整数" }
            AgentVncInput.Drag(geometryId(), args.point("x", "y"), args.point("toX", "toY"), duration)
        }
        "scroll" -> {
            args.requireOnly("action", "geometryId", "x", "y", "steps")
            val steps = args.integer("steps")
            require(steps != 0) { "steps 不能为 0" }
            AgentVncInput.Scroll(geometryId(), args.point("x", "y"), steps)
        }
        "key" -> {
            args.requireOnly("action", "keysym")
            val symbol = args.integer("keysym")
            require(symbol > 0) { "keysym 必须为正整数" }
            AgentVncInput.Key(symbol)
        }
        "text" -> {
            args.requireOnly("action", "text")
            AgentVncInput.Text(args.nonEmptyString("text"))
        }
        else -> error("不支持的 VNC 输入动作")
    }

private fun JSONObject.requireOnly(vararg keys: String) {
    // 错误不回显字段名、字段值或整包参数：拒绝附带凭据的请求也不应泄露凭据。
    require(this.keys().asSequence().all { it in keys }) { "VNC 工具收到未声明的参数" }
}

private fun JSONObject.nonEmptyString(key: String): String {
    val raw = opt(key)
    require(raw is String && raw.isNotEmpty()) { "$key 必须为非空字符串" }
    return raw
}

private fun JSONObject.integer(key: String): Int {
    val raw = opt(key)
    require(raw is Int) { "$key 必须为整数" }
    return raw
}

private fun JSONObject.point(x: String, y: String): AgentVncPoint {
    fun coordinate(name: String): Float {
        val raw = (opt(name) as? Number)?.toDouble()
        require(raw != null && raw in 0.0..1.0) { "$name 必须是 0 到 1 的归一化坐标" }
        return raw.toFloat()
    }
    return AgentVncPoint(coordinate(x), coordinate(y))
}
