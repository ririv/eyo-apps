package com.ririv.guidanceprobe

import android.annotation.SuppressLint
import android.graphics.RectF
import androidx.compose.remote.creation.RemoteComposeWriter
import androidx.compose.remote.creation.json.RemoteComposeJsonParser
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.platform.AndroidRcPlatformServices
import org.json.JSONArray
import org.json.JSONObject

/** Builds known drawing fixtures. This demo does not accept untrusted Remote Compose documents. */
@SuppressLint("RestrictedApiAndroidX", "RestrictedApi")
internal object GuidanceDocument {
    const val OFFSET = "markerX"

    fun target(width: Int, height: Int, bounds: RectF, density: Float): RemoteDocument {
        val x = bounds.centerX()
        val y = bounds.top
        val arrowStart = x - 34 * density
        val arrowTop = y - 54 * density
        val arrowEnd = y - 8 * density
        // alpha26 的字符串路径解析器不支持 Q；结构化路径支持二次曲线。
        val arrow = JSONArray()
            .put(point("moveTo", arrowStart, arrowTop))
            .put(command("quadTo").put("x1", x + 22 * density).put("y1", arrowTop).put("x2", x).put("y2", arrowEnd))
            .put(point("moveTo", x - 6 * density, arrowEnd - 11 * density))
            .put(point("lineTo", x, arrowEnd))
            .put(point("lineTo", x + 10 * density, arrowEnd - 7 * density))
        val border = RectF(bounds).apply { inset(-4 * density, -4 * density) }
        val note = RectF(16 * density, y - 112 * density, width - 16 * density, y - 72 * density)
        val commands = JSONArray().apply {
            put(paint("#FF163046", "fill"))
            put(box(note, 13 * density))
            put(paint("#FFF1FAFF", "fill", textSize = 14 * density))
            put(text("这行固定不动 · 蓝色标注可以独立移动", width / 2f, note.centerY()))
            put(command("save"))
            put(command("translate").put("dx", "@$OFFSET").put("dy", 0))
            put(paint("#FF57D9FF", "stroke", width = 3 * density))
            put(box(border, 13 * density))
            put(command("drawPath").put("path", "@paths.arrow"))
            put(command("restore"))
        }
        val resources = JSONObject()
            .put("variables", JSONObject().put(OFFSET, JSONObject().put("value", 0).put("export", true)))
            .put("paths", JSONObject().put("arrow", arrow))
        return compile(width, height, commands, resources)
    }

    fun external(width: Int, height: Int, density: Float): RemoteDocument {
        val label = RectF(16 * density, height - 145 * density, width - 16 * density, height - 95 * density)
        val commands = JSONArray()
            .put(paint("#FF163046", "fill"))
            .put(box(label, 14 * density))
            .put(paint("#FFF1FAFF", "fill", textSize = 14 * density))
            .put(text("跨应用浮层 · 可以照常操作底下的页面", width / 2f, label.centerY()))
        return compile(width, height, commands)
    }

    private fun compile(width: Int, height: Int, commands: JSONArray, resources: JSONObject = JSONObject()): RemoteDocument {
        val json = JSONObject().put("header", JSONObject().put("width", width).put("height", height))
            .put("root", command("canvas").put("modifiers", JSONArray().put("fillMaxSize")).put("commands", commands))
        json.put("resources", resources)
        val writer = RemoteComposeWriter(AndroidRcPlatformServices(), 7)
        RemoteComposeJsonParser(writer).parse(json.toString())
        return RemoteDocument(writer.encodeToByteArray())
    }

    private fun command(type: String) = JSONObject().put("type", type)

    private fun point(type: String, x: Float, y: Float) = command(type).put("x", x).put("y", y)

    private fun paint(color: String, style: String, width: Float? = null, textSize: Float? = null): JSONObject {
        val attributes = JSONObject().put("color", color).put("style", style)
        if (width != null) attributes.put("strokeWidth", width).put("strokeCap", "round").put("strokeJoin", "round")
        if (textSize != null) attributes.put("textSize", textSize)
        return command("paint").put("ops", JSONArray().put(attributes))
    }

    private fun box(rect: RectF, radius: Float) = command("drawRoundRect")
        .put("left", rect.left).put("top", rect.top).put("right", rect.right).put("bottom", rect.bottom)
        .put("rx", radius).put("ry", radius)

    private fun text(value: String, x: Float, y: Float) = command("drawTextAnchored")
        .put("text", value).put("x", x).put("y", y).put("panX", 0).put("panY", 0)
}
