package com.ririv.infinity.floatingchat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingInteractionTest {
    @Test
    fun `命令预览保留原始多行文本和目录并区分默认展开模式`() {
        val command = JSONObject().put("text", "pwd\nls -la").put("cwd", "/workspace")
        assertEquals(FloatingCommandPreview("pwd\nls -la", "/workspace"),
            FloatingCommandPreview.parse(command))
        assertEquals(FloatingCommandPreview("pwd\nls -la", null), FloatingCommandPreview.parse(command.put("cwd", JSONObject.NULL)))
    }

    @Test
    fun `待办投影区分表单字段与服务端动作`() {
        val request = FloatingAttention.parse(JSONObject("""
            {"type":"waiting","key":"thread/approval","label":"等待审批","title":"连接",
             "details":["测试主机"],
             "body":{"type":"form","footerToggle":null,"fields":[{"type":"text","id":"secret","label":"口令","style":"secret",
                        "required":"nonempty","initial":""}]},
             "actions":[{"type":"cancel","id":"decline","label":"拒绝","icon":"close"},
                        {"type":"submit","id":"turn","label":"仅本轮","icon":"check"},
                        {"type":"submit","id":"strictTurn","label":"严格复核","icon":"shield-check"},
                        {"type":"submit","id":"session","label":"本会话","icon":"check-check"}],
             "permissions":[{"kind":"read","name":"读取","label":"读取 · 2 项",
                             "entries":["/workspace/a;b","/workspace/c"]}]}
        """.trimIndent())) as FloatingAttention.Waiting

        assertEquals("thread/approval", request.key)
        assertEquals(listOf("测试主机"), request.details)
        assertEquals(
            FloatingField.Text("secret", "口令", null, FloatingField.Style.SECRET, "", FloatingField.Required.NONEMPTY),
            (request.body as FloatingInteractionBody.Form).fields.single(),
        )
        assertEquals(listOf("decline", "turn", "strictTurn", "session"), request.actions.map { it.id })
        assertEquals(
            listOf(FloatingActionIcon.CLOSE, FloatingActionIcon.CONFIRM, FloatingActionIcon.STRICT_TURN, FloatingActionIcon.SESSION),
            request.actions.map { it.icon },
        )
        assertEquals(
            FloatingPermissionGroup(FloatingPermissionGroup.Kind.READ, "读取", "读取 · 2 项",
                listOf("/workspace/a;b", "/workspace/c")),
            request.permissions.single(),
        )
    }

    @Test
    fun `记住密码作为底部控件而不是正文输入`() {
        val body = FloatingInteractionBody.parse(JSONObject("""
            {"type":"form","fields":[{"type":"text","id":"secret","label":"密码","style":"secret","initial":""}],
             "footerToggle":{"id":"remember","label":"记住密码"}}
        """.trimIndent())) as FloatingInteractionBody.Form

        assertEquals(listOf("secret"), body.fields.map { it.id })
        assertEquals(FloatingInteractionBody.FooterToggle("remember", "记住密码"), body.footerToggle)
    }

    @Test
    fun `问卷按题分组且保留所有答复字段的顺序`() {
        val request = FloatingAttention.parse(JSONObject("""
            {"type":"waiting","key":"thread/input","label":"等待回答","title":"等待回答","details":[],
             "body":{"type":"questionnaire","pages":[
               {"fields":[{"type":"text","id":"note:0","label":"题目一","style":"multiline","initial":""}]},
               {"fields":[{"type":"choice","id":"choice:1","label":"题目二","required":false,"options":[{"value":"A","label":"A"}]},
                          {"type":"text","id":"note:1","label":"补充","style":"secret","initial":""}]}
             ]},
             "actions":[{"type":"cancel","id":"cancel","label":"取消","icon":"close"},
                        {"type":"submit","id":"submit","label":"提交","icon":"check"}],"permissions":[]}
        """.trimIndent())) as FloatingAttention.Waiting
        val body = request.body as FloatingInteractionBody.Questionnaire

        assertEquals(listOf(listOf("note:0"), listOf("choice:1", "note:1")), body.pages.map { page ->
            page.fields.map { it.id }
        })
        assertEquals(listOf("note:0", "choice:1", "note:1"), body.fields.map { it.id })
    }
}
