package com.ririv.infinity.accessibility

import org.json.JSONArray
import org.json.JSONObject

internal data class UiTreeBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal interface UiTreeNode {
    val visible: Boolean
    val sensitive: Boolean
    val editable: Boolean
    val childCount: Int
    val text: CharSequence?
    val description: CharSequence?
    val role: CharSequence?
    val bounds: UiTreeBounds
    val states: List<String>
    fun child(index: Int): UiTreeNode?
}

/** A bounded snapshot; node indices refer only to the nodes in this response. */
internal class AccessibilityUiTree private constructor(val nodes: JSONArray, val truncated: Boolean) {
    companion object {
        private const val MAX_NODES = 120
        private const val MAX_READS = 360
        private const val MAX_DEPTH = 24
        private const val MAX_TEXT_LENGTH = 96

        fun read(root: UiTreeNode): AccessibilityUiTree {
            val nodes = JSONArray()
            var reads = 0
            var truncated = false
            fun visit(node: UiTreeNode, parent: Int?, depth: Int) {
                if (!node.visible || node.sensitive) return
                val index = nodes.length()
                val editable = node.editable
                val bounds = node.bounds
                val item = JSONObject()
                    .put("role", node.role.bounded().substringAfterLast('.'))
                    .put("bounds", JSONArray(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)))
                    .put("states", JSONArray(node.states))
                if (parent != null) item.put("parent", parent)
                if (!editable) {
                    val text = node.text.bounded()
                    val description = node.description.bounded()
                    if (text.isNotBlank()) item.put("text", text)
                    if (description.isNotBlank() && description != text) item.put("description", description)
                }
                nodes.put(item)
                // 不读取输入框的值，也不遍历可能重复暴露该值的子节点。
                if (editable) return
                val childCount = node.childCount
                if (childCount > 0 && depth >= MAX_DEPTH) {
                    truncated = true
                    return
                }
                for (i in 0 until childCount) {
                    if (nodes.length() >= MAX_NODES || reads >= MAX_READS) {
                        truncated = true
                        return
                    }
                    reads++
                    node.child(i)?.let { visit(it, index, depth + 1) }
                }
            }
            visit(root, parent = null, depth = 0)
            return AccessibilityUiTree(nodes, truncated)
        }

        private fun CharSequence?.bounded(): String {
            if (this == null) return ""
            var end = minOf(length, MAX_TEXT_LENGTH)
            if (end < length && end > 0 && this[end - 1].isHighSurrogate()) end--
            return subSequence(0, end).toString().trim()
        }
    }
}
