package com.ririv.infinity.accessibility

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

internal class AndroidUiTreeNode(private val node: AccessibilityNodeInfo) : UiTreeNode {
    override val visible get() = node.isVisibleToUser
    override val sensitive get() =
        node.isPassword || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)
    override val editable get() = node.isEditable
    override val childCount get() = node.childCount
    override val text get() = node.text
    override val description get() = node.contentDescription
    override val role get() = node.className
    override val bounds: UiTreeBounds
        get() = Rect().also(node::getBoundsInScreen).let { UiTreeBounds(it.left, it.top, it.right, it.bottom) }
    override val states: List<String>
        get() = buildList {
            if (node.isClickable) add("clickable")
            if (node.isLongClickable) add("longClickable")
            if (node.isScrollable) add("scrollable")
            if (node.isEditable) add("editable")
            if (node.isFocused) add("focused")
            if (node.isSelected) add("selected")
            if (!node.isEnabled) add("disabled")
            if (node.isCheckable) {
                if (Build.VERSION.SDK_INT >= 36) {
                    add(when (node.checked) {
                        AccessibilityNodeInfo.CHECKED_STATE_TRUE -> "checked"
                        AccessibilityNodeInfo.CHECKED_STATE_PARTIAL -> "partiallyChecked"
                        else -> "unchecked"
                    })
                } else {
                    @Suppress("DEPRECATION")
                    add(if (node.isChecked) "checked" else "unchecked")
                }
            }
        }

    override fun child(index: Int): UiTreeNode? = node.getChild(index)?.let(::AndroidUiTreeNode)
}
