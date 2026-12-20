package com.ririv.infinity.phonecontrol

import com.ririv.infinity.screenguidance.GuidanceDrawing
import org.json.JSONArray
import org.json.JSONObject

/** Model-facing schema for the restricted drawing values understood by the app. */
internal object PrimaryScreenGuidanceSchema {
    fun shapes(): JSONObject = array(1, 16, JSONObject().put("oneOf", JSONArray().apply {
        put(shape("box", "from" to point(), "to" to point()))
        put(shape("arrow", "from" to point(), "to" to point()))
        put(shape("path", "points" to array(2, 40, point())))
        put(shape("label", "at" to point(), "text" to JSONObject().put("type", "string")
            .put("minLength", 1).put("maxLength", 48)))
    }))

    private fun array(min: Int, max: Int, item: JSONObject) = JSONObject().put("type", "array")
        .put("minItems", min).put("maxItems", max).put("items", item)

    private fun point() = array(2, 2, JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1))

    private fun shape(type: String, vararg fields: Pair<String, JSONObject>): JSONObject {
        val properties = JSONObject().put("type", JSONObject().put("type", "string").put("enum", JSONArray(listOf(type))))
            .put("color", JSONObject().put("type", "string").put("enum", JSONArray(GuidanceDrawing.Ink.entries.map { it.wire })))
        fields.forEach { (name, value) -> properties.put(name, value) }
        return JSONObject().put("type", "object").put("properties", properties)
            .put("required", JSONArray(listOf("type", "color") + fields.map { it.first }))
            .put("additionalProperties", false)
    }
}
