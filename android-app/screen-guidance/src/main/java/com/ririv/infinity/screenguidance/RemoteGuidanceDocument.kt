package com.ririv.infinity.screenguidance

import android.annotation.SuppressLint
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.remote.creation.RemoteComposeWriter
import androidx.compose.remote.creation.json.RemoteComposeJsonParser
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.platform.AndroidRcPlatformServices
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** Adapts the app's drawing values to the pinned Remote Compose implementation. */
@SuppressLint("RestrictedApiAndroidX", "RestrictedApi")
internal class RemoteGuidanceDocument(private val width: Int, private val height: Int, private val dp: Float) {
    private val draws = JSONArray()
    private val paths = JSONObject()
    private data class Pixel(val x: Float, val y: Float)

    fun compile(drawing: GuidanceDrawing): RemoteDocument {
        drawing.marks.forEach { mark ->
            paint(mark.ink.color, stroke = true)
            when (mark) {
                is GuidanceDrawing.Mark.Box -> {
                    val a = pixel(mark.from); val b = pixel(mark.to)
                    box(a.x, a.y, b.x, b.y, 8 * dp)
                }
                is GuidanceDrawing.Mark.Arrow -> arrow(pixel(mark.from), pixel(mark.to))
                is GuidanceDrawing.Mark.Path -> path(mark.points.map(::pixel))
                is GuidanceDrawing.Mark.Label -> label(mark)
            }
        }
        val json = JSONObject().put("header", JSONObject().put("width", width).put("height", height))
            .put("root", op("canvas").put("modifiers", JSONArray().put("fillMaxSize")).put("commands", draws))
            .put("resources", JSONObject().put("paths", paths))
        val writer = RemoteComposeWriter(AndroidRcPlatformServices(), 7)
        RemoteComposeJsonParser(writer).parse(json.toString())
        return RemoteDocument(writer.encodeToByteArray())
    }

    private fun pixel(p: GuidanceDrawing.Point) = Pixel(p.x * (width - 1), p.y * (height - 1))

    private fun arrow(start: Pixel, tip: Pixel) {
        val dx = tip.x - start.x; val dy = tip.y - start.y
        val length = hypot(dx, dy)
        if (length < 1f) return
        val head = minOf(15 * dp, length * 0.45f)
        val x = dx / length * head; val y = dy / length * head
        path(listOf(start, tip))
        path(listOf(Pixel(tip.x - x + y * 0.56f, tip.y - y - x * 0.56f), tip,
            Pixel(tip.x - x - y * 0.56f, tip.y - y + x * 0.56f)))
    }

    private fun label(mark: GuidanceDrawing.Mark.Label) {
        val textSize = 14 * dp
        val measure = TextPaint().apply { this.textSize = textSize }
        val padding = 10 * dp
        val margin = 4 * dp
        val text = TextUtils.ellipsize("AI：${mark.text}", measure, width - (margin + padding) * 2,
            TextUtils.TruncateAt.END).toString()
        val w = measure.measureText(text) + padding * 2
        val h = 32 * dp
        val at = pixel(mark.at)
        val left = (at.x - w / 2).coerceIn(margin, (width - margin - w).coerceAtLeast(margin))
        val top = (at.y - h / 2).coerceIn(margin, height - margin - h)
        paint("#FF102536")
        box(left, top, left + w, top + h, 8 * dp)
        paint(mark.ink.color, textSize = textSize)
        draws.put(op("drawTextAnchored").put("text", text).put("x", left + w / 2).put("y", top + h / 2)
            .put("panX", 0).put("panY", 0))
    }

    private fun paint(color: String, stroke: Boolean = false, textSize: Float? = null) {
        val paint = JSONObject().put("color", color).put("style", if (stroke) "stroke" else "fill")
        if (stroke) paint.put("strokeWidth", 3 * dp).put("strokeCap", "round").put("strokeJoin", "round")
        if (textSize != null) paint.put("textSize", textSize)
        draws.put(op("paint").put("ops", JSONArray().put(paint)))
    }

    private fun path(points: List<Pixel>) {
        val id = "path${paths.length()}"
        val commands = JSONArray()
        points.forEachIndexed { index, p ->
            commands.put(op(if (index == 0) "moveTo" else "lineTo").put("x", p.x).put("y", p.y))
        }
        paths.put(id, commands)
        draws.put(op("drawPath").put("path", "@paths.$id"))
    }

    private fun box(x1: Float, y1: Float, x2: Float, y2: Float, radius: Float) {
        draws.put(op("drawRoundRect").put("left", x1).put("top", y1).put("right", x2).put("bottom", y2)
            .put("rx", radius).put("ry", radius))
    }

    private fun op(type: String) = JSONObject().put("type", type)
}
