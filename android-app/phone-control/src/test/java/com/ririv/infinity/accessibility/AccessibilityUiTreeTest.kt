package com.ririv.infinity.accessibility

import org.junit.Assert.*
import org.junit.Test

class AccessibilityUiTreeTest {
    private data class Node(
        private val label: String = "",
        override val description: String? = null,
        override val visible: Boolean = true,
        override val sensitive: Boolean = false,
        override val editable: Boolean = false,
        private val children: List<Node> = emptyList(),
    ) : UiTreeNode {
        override val text: String
            get() {
                check(!sensitive && !editable && visible) { "不能访问被排除节点的文字" }
                return label
            }
        override val role = "android.widget.Button"
        override val bounds = UiTreeBounds(10, 20, 110, 70)
        override val states = if (editable) listOf("editable") else listOf("clickable")
        override val childCount get() = children.size
        override fun child(index: Int): UiTreeNode = children[index]
    }

    @Test
    fun `输出可见控件层级状态和坐标并过滤敏感子树及输入值`() {
        val nested = Node(children = listOf(Node("确定", description = "确定")))
        val root = Node(children = listOf(
            Node("隐藏正文", visible = false),
            Node("密码", sensitive = true, children = listOf(Node("secret"))),
            Node("账号值", description = "不能输出", editable = true, children = listOf(Node("回显的账号"))),
            nested,
        ))
        val tree = AccessibilityUiTree.read(root)
        assertFalse(tree.truncated)
        assertEquals(4, tree.nodes.length())
        assertFalse(tree.nodes.getJSONObject(0).has("parent"))
        assertEquals("editable", tree.nodes.getJSONObject(1).getJSONArray("states").getString(0))
        assertFalse(tree.nodes.getJSONObject(1).has("text"))
        assertFalse(tree.nodes.getJSONObject(1).has("description"))
        val button = tree.nodes.getJSONObject(3)
        assertEquals("确定", button.getString("text"))
        assertEquals("Button", button.getString("role"))
        assertEquals("[10,20,110,70]", button.getJSONArray("bounds").toString())
        assertEquals(2, button.getInt("parent"))
        assertFalse(button.has("description"))
    }

    @Test
    fun `结果受节点数访问数及深度限制`() {
        val wide = AccessibilityUiTree.read(Node(children = List(400) { Node("按钮") }))
        assertEquals(120, wide.nodes.length())
        assertTrue(wide.truncated)
        val mostlyHidden = AccessibilityUiTree.read(Node(children = List(400) { Node(visible = false) }))
        assertEquals(1, mostlyHidden.nodes.length())
        assertTrue(mostlyHidden.truncated)
        val deep = AccessibilityUiTree.read((1..100).fold(Node()) { node, _ -> Node(children = listOf(node)) })
        assertEquals(25, deep.nodes.length())
        assertTrue(deep.truncated)
    }

    @Test
    fun `截断文本不拆开 UTF16 代理对`() {
        val tree = AccessibilityUiTree.read(Node("A".repeat(95) + "🎉"))
        assertEquals("A".repeat(95), tree.nodes.getJSONObject(0).getString("text"))
    }
}
