package com.ririv.infinity.screenguidance

import org.json.JSONArray
import org.json.JSONObject

/** Finite, normalized drawing values; the tool never accepts executable drawing code. */
data class GuidanceDrawing private constructor(val marks: List<Mark>) {
    data class Point private constructor(val x: Float, val y: Float) {
        companion object {
            fun of(x: Float, y: Float): Point {
                require(x in 0f..1f && y in 0f..1f) { "标注坐标必须在 0 到 1 之间" }
                return Point(x, y)
            }
        }
    }

    enum class Ink(val wire: String, internal val color: String) {
        Blue("blue", "#FF57D9FF"), Yellow("yellow", "#FFFFDF72"), Mint("mint", "#FF78E8AD"),
    }

    sealed interface Mark {
        val ink: Ink
        data class Box(val from: Point, val to: Point, override val ink: Ink) : Mark
        data class Arrow(val from: Point, val to: Point, override val ink: Ink) : Mark
        data class Path(val points: List<Point>, override val ink: Ink) : Mark
        data class Label(val at: Point, val text: String, override val ink: Ink) : Mark
    }

    companion object {
        fun parse(source: JSONArray): GuidanceDrawing {
            require(source.length() in 1..16) { "一次标注须包含 1 到 16 个图形" }
            return GuidanceDrawing(List(source.length()) { index -> parseMark(source.getJSONObject(index)) })
        }

        private fun parseMark(json: JSONObject): Mark {
            val type = json.getString("type")
            val ink = Ink.entries.singleOrNull { it.wire == json.getString("color") }
                ?: error("标注颜色须为 blue、yellow 或 mint")
            fun fields(vararg names: String) {
                require(json.keys().asSequence().toSet() == names.toSet() + setOf("type", "color")) { "$type 标注的字段错误" }
            }
            return when (type) {
                "box", "arrow" -> {
                    fields("from", "to")
                    val from = point(json.getJSONArray("from")); val to = point(json.getJSONArray("to"))
                    if (type == "box") {
                        require(from.x < to.x && from.y < to.y) { "描边的 from 须在 to 的左上方" }
                        Mark.Box(from, to, ink)
                    } else {
                        require(from != to) { "箭头的起点和终点不能相同" }
                        Mark.Arrow(from, to, ink)
                    }
                }
                "path" -> {
                    fields("points")
                    val points = json.getJSONArray("points")
                    require(points.length() in 2..40) { "路径须包含 2 到 40 个点" }
                    Mark.Path(List(points.length()) { point(points.getJSONArray(it)) }, ink)
                }
                "label" -> {
                    fields("at", "text")
                    val text = json.getString("text").trim()
                    require(text.isNotEmpty() && text.codePointCount(0, text.length) <= 48 &&
                        text.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) {
                        "标注文字须为 1 到 48 个字符的单行文字"
                    }
                    Mark.Label(point(json.getJSONArray("at")), text, ink)
                }
                else -> error("不支持的标注类型：$type")
            }
        }

        private fun point(value: JSONArray): Point {
            require(value.length() == 2 && value.opt(0) is Number && value.opt(1) is Number) {
                "标注点须为 [x, y]"
            }
            return Point.of(value.getDouble(0).toFloat(), value.getDouble(1).toFloat())
        }
    }
}
