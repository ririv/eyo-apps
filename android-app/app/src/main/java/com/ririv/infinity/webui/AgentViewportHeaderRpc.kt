package com.ririv.infinity.webui

import android.webkit.WebView
import androidx.compose.ui.unit.IntRect
import com.ririv.infinity.agentviewport.AgentViewportHeaderPlacement
import com.ririv.infinity.agentviewport.AgentViewportHeaderUi
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import org.json.JSONObject
import kotlin.math.roundToInt

/** 在主线程把 Web 标题栏的 CSS 坐标映射到当前 Activity 窗口。 */
internal class AgentViewportHeaderRpc(
    private val viewport: AgentViewportViewModel,
    private val header: AgentViewportHeaderUi,
) {
    private var webView: WebView? = null

    fun bind(view: WebView?) {
        if (webView !== view) header.clear()
        webView = view
    }

    fun clear() = header.clear()

    fun handle(request: JSONObject): String {
        val id = request.opt("id")
        return try {
            val params = request.getJSONObject("params")
            val threadId = AgentViewportThreadId(params.getString("threadId"))
            val action = params.getString("action")
            if (action == "clear") {
                header.clear(threadId)
                return createResponse(id)
            }
            val visible = viewport.state.value.visibleViewport
            if (visible?.threadId != threadId) return createErrorResponse(id, -32004, "workspace not active")
            val view = checkNotNull(webView) { "标题栏宿主未附着" }
            val rect = params.getJSONObject("rect")
            val scale = rect.getDouble("scale")
            require(scale.isFinite() && scale > 0) { "无效的标题栏像素比例" }
            val origin = IntArray(2).also(view::getLocationInWindow)
            fun pixel(key: String): Int {
                val value = rect.getDouble(key) * scale
                require(value.isFinite() && value in -1.0..maxOf(view.width, view.height).toDouble() + 1) {
                    "无效的标题栏范围"
                }
                return value.roundToInt()
            }
            val frame = IntRect(
                origin[0] + pixel("left"), origin[1] + pixel("top"),
                origin[0] + pixel("right"), origin[1] + pixel("bottom"),
            )
            val placement = AgentViewportHeaderPlacement(frame, pixel("glyphSize"))
            if (action != "place") return createErrorResponse(id, -32602, "unsupported workspace header action")
            header.place(threadId, placement)
            createResponse(id)
        } catch (error: Exception) {
            createErrorResponse(id, -32602, error.message ?: "invalid workspace header")
        }
    }
}
