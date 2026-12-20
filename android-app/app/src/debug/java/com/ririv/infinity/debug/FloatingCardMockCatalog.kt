package com.ririv.infinity.debug

import com.ririv.infinity.webui.FloatingInteractionProjection
import com.ririv.infinity.webui.FloatingPendingInteraction
import com.ririv.infinity.webui.NativeAppServerClient
import com.ririv.infinity.webui.ServerInteractionKind
import org.json.JSONArray
import org.json.JSONObject

internal enum class FloatingCardMockGroup(val label: String) {
    COMMAND("命令审批"),
    PERMISSION("额外权限"),
    FILE("文件修改审批"),
    QUESTION("询问"),
    PHONE("手机操控"),
    SSH("连接 SSH"),
    MCP("MCP 请求"),
}

/** Floating-card fixtures never call the app server or a real reply bridge. */
internal enum class FloatingCardMock(
    val group: FloatingCardMockGroup,
    val label: String,
    private val fixture: (String) -> FloatFixture,
) {
    COMMAND(FloatingCardMockGroup.COMMAND, "短命令", { id -> command(id) }),
    COMMAND_LONG(FloatingCardMockGroup.COMMAND, "长命令", ::longCommand),
    NETWORK_COMMAND(FloatingCardMockGroup.COMMAND, "访问网络", { id ->
        request(id, ServerInteractionKind.COMMAND_APPROVAL,
            "reason" to "访问项目文档", "networkApprovalContext" to json("host" to "docs.example.invalid"))
    }),
    NETWORK_PERMISSION(FloatingCardMockGroup.PERMISSION, "仅网络权限", { id ->
        request(id, ServerInteractionKind.PERMISSION_APPROVAL, "permissions" to json("network" to json("enabled" to true)))
    }),
    FILE_CHANGE(FloatingCardMockGroup.FILE, "有改动清单", { id ->
        FloatFixture.Server(NativeAppServerClient.Request(id, ServerInteractionKind.FILE_APPROVAL, JSONObject()),
            listOf("新增  docs/preview.md", "修改  src/example.ts", "删除  src/obsolete.ts"))
    }),
    QUESTION(FloatingCardMockGroup.QUESTION, "单题", { id ->
        request(id, ServerInteractionKind.USER_INPUT, "questions" to JSONArray(listOf(layoutQuestion())))
    }),
    QUESTIONS(FloatingCardMockGroup.QUESTION, "多题和保密输入", { id ->
        request(id, ServerInteractionKind.USER_INPUT, "questions" to JSONArray(listOf(layoutQuestion(),
            json("id" to "note", "question" to "输入一段测试备注", "isSecret" to true))))
    }),
    ADB(FloatingCardMockGroup.PHONE, "本机 ADB", { id -> phone(id, "adb") }),
    SHIZUKU_SHELL(FloatingCardMockGroup.PHONE, "Shizuku Shell", { id -> phone(id, "shizuku", "shizuku", "shell") }),
    SHIZUKU_ROOT(FloatingCardMockGroup.PHONE, "Shizuku root", { id -> phone(id, "shizuku", "shizuku", "root") }),
    SUI_ROOT(FloatingCardMockGroup.PHONE, "Sui root", { id -> phone(id, "shizuku", "sui", "root") }),
    MCP_FORM(FloatingCardMockGroup.MCP, "表单", { id ->
        request(id, ServerInteractionKind.MCP_FORM,
            "message" to "示例工具需要确认导出参数。",
            "requestedSchema" to json(
                "required" to array("count", "format"),
                "properties" to json(
                    "count" to json("type" to "integer", "title" to "份数"),
                    "scale" to json("type" to "number", "title" to "比例"),
                    "format" to json("type" to "string", "title" to "格式", "enum" to array("Markdown", "纯文本")),
                    "note" to json("type" to "string", "title" to "备注"),
                    "includeNotes" to json("type" to "boolean", "title" to "包含注释"),
                ),
            ))
    }),
    SSH_PASSWORD(FloatingCardMockGroup.SSH, "输入密码", { id -> ssh(id, SshPreview.PASSWORD) }),
    PATCH_PENDING(FloatingCardMockGroup.FILE, "清单待到达", { id ->
        request(id, ServerInteractionKind.FILE_APPROVAL)
    }),
    MIXED_PERMISSIONS(FloatingCardMockGroup.PERMISSION, "网络与文件权限", ::mixedPermissions),
    COMMAND_ACTIONS(FloatingCardMockGroup.COMMAND, "会话和规则选项", ::commandActions),
    SSH_FIRST_USE(FloatingCardMockGroup.SSH, "首次核对指纹", { id -> ssh(id, SshPreview.FIRST_USE) }),
    SSH_SAVED(FloatingCardMockGroup.SSH, "已保存密码", { id -> ssh(id, SshPreview.SAVED_PASSWORD) }),
    SSH_KEY(FloatingCardMockGroup.SSH, "私钥口令", { id -> ssh(id, SshPreview.PRIVATE_KEY) }),
    SSH_CHANGED(FloatingCardMockGroup.SSH, "指纹变化", { id -> ssh(id, SshPreview.HOST_CHANGED) }),
    MCP_MULTIPLE(FloatingCardMockGroup.MCP, "多选表单", ::mcpMultiple),
    MCP_URL(FloatingCardMockGroup.MCP, "网页授权", ::mcpUrl),
    ;

    fun build(id: String, projector: FloatingInteractionProjection): FloatingPendingInteraction = when (val source = fixture(id)) {
        is FloatFixture.Server -> projector.build(source.request, source.fileDetails)
        is FloatFixture.Host -> projector.buildHost(source.request)
    }

    fun serverKind(): ServerInteractionKind? = (fixture(name) as? FloatFixture.Server)?.request?.kind
}

private sealed interface FloatFixture {
    data class Server(val request: NativeAppServerClient.Request, val fileDetails: List<String> = emptyList()) : FloatFixture
    data class Host(val request: NativeAppServerClient.HostRequest) : FloatFixture

}

private fun command(id: String, reason: String? = null) = request(id, ServerInteractionKind.COMMAND_APPROVAL,
    "command" to """/system/bin/sh -c "sh -c 'echo Infinity-preview'" """.trimEnd(),
    "infinityDisplayCommand" to "sh -c 'echo Infinity-preview'", "cwd" to "/workspace/demo", "reason" to reason)

private fun longCommand(id: String) = request(id, ServerInteractionKind.COMMAND_APPROVAL,
    "command" to (1..8).joinToString(" &&\n") { """printf '%s\n' "Preview step $it"""" },
    "cwd" to "/workspace/demo", "reason" to "预览多行命令",
    "availableDecisions" to JSONArray(listOf("accept", rememberPrefix("printf"), "decline")))

private fun rememberPrefix(vararg command: String) =
    json("acceptWithExecpolicyAmendment" to json("execpolicy_amendment" to array(*command)))

private fun phone(id: String, type: String, product: String? = null, identity: String? = null) =
    host(id, "phoneControlApproval", json("type" to type, "product" to product, "identity" to identity))

private fun layoutQuestion() = json("id" to "layout", "question" to "你希望使用哪种布局？", "isOther" to true,
    "options" to JSONArray(listOf(
        json("label" to "列表", "description" to "按顺序展示"),
        json("label" to "网格", "description" to "并排展示"),
    )))

private fun request(id: String, kind: ServerInteractionKind, vararg fields: Pair<String, Any?>) =
    FloatFixture.Server(NativeAppServerClient.Request(id, kind, json(*fields)))

private fun host(id: String, kind: String, prompt: JSONObject) =
    FloatFixture.Host(NativeAppServerClient.HostRequest(id, kind, json("request" to prompt)))

private fun mixedPermissions(id: String): FloatFixture.Server {
    fun rule(access: String, path: String) = json("access" to access, "path" to json("type" to "path", "path" to path))
    return request(id, ServerInteractionKind.PERMISSION_APPROVAL,
        "reason" to "示例任务读取资料并写入报告",
        "permissions" to json("network" to json("enabled" to true), "fileSystem" to json(
            "entries" to JSONArray(listOf(rule("read", "/workspace/demo/input"),
                rule("write", "/workspace/demo/output"), rule("deny", "/workspace/demo/private"))),
        )))
}

private fun commandActions(id: String): FloatFixture.Server {
    fun network(action: String) = json("applyNetworkPolicyAmendment" to
        json("network_policy_amendment" to json("host" to "docs.example.invalid", "action" to action)))
    return request(id, ServerInteractionKind.COMMAND_APPROVAL,
        "command" to "printf 'Infinity preview'", "reason" to "显示一段示例文字",
        "networkApprovalContext" to json("host" to "docs.example.invalid"),
        "availableDecisions" to JSONArray(listOf("decline", "cancel", "accept", "acceptForSession",
            rememberPrefix("printf"),
            network("allow"), network("deny"))))
}

private enum class SshPreview { PASSWORD, FIRST_USE, SAVED_PASSWORD, PRIVATE_KEY, HOST_CHANGED }

private fun ssh(id: String, variant: SshPreview): FloatFixture.Host {
    fun fingerprint(value: String) = json("sha256Fingerprint" to value)
    val verification = when (variant) {
        SshPreview.FIRST_USE -> json("type" to "confirmFirstUse", "observed" to fingerprint("SHA256:demoFirstUse"))
        SshPreview.HOST_CHANGED -> json("type" to "hostKeyChanged", "trusted" to fingerprint("SHA256:demoPrevious"),
            "observed" to fingerprint("SHA256:demoCurrent"))
        else -> json("type" to "ready", "verification" to json("type" to "sha256Fingerprint", "fingerprint" to "SHA256:demo"))
    }
    val auth = if (variant == SshPreview.PRIVATE_KEY) json("type" to "privateKeyFile", "path" to "/mock/id_ed25519")
        else json("type" to "password")
    val password = when (variant) {
        SshPreview.PRIVATE_KEY -> "unsupported"
        SshPreview.SAVED_PASSWORD -> "saved"
        else -> "notSaved"
    }
    return host(id, "executionApproval", json("type" to "connect", "verification" to verification,
        "profile" to json("displayName" to "Demo SSH", "host" to "demo.example.invalid", "port" to 22,
            "username" to "demo", "authentication" to auth),
        "passwordStatus" to json("type" to password), "bindCurrentThread" to true))
}

private fun mcpMultiple(id: String) = request(id, ServerInteractionKind.MCP_FORM,
    "serverName" to "demo-export", "message" to "选择要包含的内容。",
    "requestedSchema" to json("required" to array("sections"), "properties" to json(
        "sections" to json("type" to "array", "title" to "导出内容", "items" to json("type" to "string",
            "enum" to array("摘要", "详细说明"))))))

private fun mcpUrl(id: String) = request(id, ServerInteractionKind.MCP_URL,
    "serverName" to "demo-connector", "message" to "外部服务需要网页授权。",
    "url" to "https://auth.example.invalid/", "elicitationId" to "mock-authorization")
private fun array(vararg values: String) = JSONArray(values.toList())
private fun json(vararg fields: Pair<String, Any?>) = JSONObject().apply { fields.forEach { (k, v) -> put(k, v) } }
