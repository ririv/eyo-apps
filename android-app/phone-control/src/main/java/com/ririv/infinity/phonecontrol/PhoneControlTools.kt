package com.ririv.infinity.phonecontrol

import com.ririv.infinity.LocalAdbViewModel.PrivilegedSource
import com.ririv.infinity.androidprivilege.PrivilegeIdentity
import com.ririv.infinity.androidprivilege.PrivilegeSource
import com.ririv.infinity.androidprivilege.PrivilegeStatus
import org.json.JSONArray
import org.json.JSONObject

/** Android 设置页与 Agent 工具共用手机控制操作，不经 Web RPC 转发。 */
interface PhoneControlAccess {
    fun snapshot(): PhoneControlSnapshot
    fun channels(): PhoneChannels
    fun deviceState(threadId: String): PhoneDeviceState
    suspend fun selectPrivilegedSource(source: PrivilegedSource)
    suspend fun authorize(authorized: Boolean)
    suspend fun pairAdb(code: String)
    suspend fun connectShizuku(identity: PrivilegeIdentity)
}

data class PhoneControlSnapshot(
    val privilegedSource: PrivilegedSource,
    val authorized: Boolean,
    val supportsAdb: Boolean,
    val privilege: PrivilegeStatus,
)

data class PhoneControlToolCall(val threadId: String, val turnId: String)
enum class PhoneControlDecision { ACCEPT, DECLINE }

sealed interface PhoneControlPrompt {
    data object Adb : PhoneControlPrompt
    data class Shizuku(val product: PrivilegeSource, val identity: PrivilegeIdentity) : PhoneControlPrompt
}

class PhoneControlTools internal constructor(
    private val control: PhoneControlAccess,
    private val confirm: suspend (PhoneControlToolCall, PhoneControlPrompt) -> PhoneControlDecision,
) {
    constructor(control: PhoneControlAccess, approval: PhoneControlApproval) : this(control, approval::request)

    fun dynamicTools(): JSONArray = JSONArray().put(
        JSONObject().put("type", "namespace").put("name", NAMESPACE)
            .put("description", "Inspect phone control capabilities and select the privileged channel for Android Shell and the secondary display. Accessibility is independent and can only be enabled by the user.")
            .put("tools", JSONArray()
                .put(tool("status", "Check local device prerequisites without acting. primaryScreen is android_screen; ask the user to wake or unlock if needed. secondaryDisplay is this thread's android_display (available: call open; open: already bound). uiTree reports independent accessibility requirements. When androidShell.status is ready, bind local:android-shell with execution_environment.bind before exec_command. Screen tools require a local environment and fresh observations for input."))
                .put(tool("select", "Select adb, shizuku or disabled for the privileged channel. Enabling a channel requires confirmation. Disabling affects only the privileged channel, never Accessibility.",
                    "source", JSONObject().put("type", "string").put("enum", JSONArray(listOf("disabled", "adb", "shizuku")))))
                .put(tool("pair_adb", "Pair local ADB using the six-digit code supplied by the user. Requires the adb source; never guess the code.",
                    "code", JSONObject().put("type", "string").put("pattern", "^[0-9]{6}$")))),
    )

    suspend fun execute(params: JSONObject): JSONObject {
        require(params.getString("namespace") == NAMESPACE) { "未知手机控制工具命名空间" }
        val arguments = params.getJSONObject("arguments")
        val threadId = requiredScopeId(params, "threadId", "缺少会话 ID")
        when (params.getString("tool")) {
            "status" -> require(arguments.length() == 0) { "status 不接受参数" }
            "select" -> {
                select(
                    parsePrivilegedSource(singleArgument(arguments, "source")),
                    PhoneControlToolCall(
                        threadId,
                        requiredScopeId(params, "turnId", "缺少轮次 ID"),
                    ),
                )
            }
            "pair_adb" -> {
                val code = singleArgument(arguments, "code")
                require(PAIRING_CODE.matches(code)) { "配对码必须为六位数字" }
                check(control.snapshot().privilegedSource == PrivilegedSource.ADB) { "请先选择本机 ADB 权限来源" }
                control.pairAdb(code)
            }
            else -> error("未知手机控制工具")
        }
        val status = control.channels().report(control.deviceState(threadId))
        return JSONObject().put("success", true).put(
            "contentItems",
            JSONArray().put(JSONObject().put("type", "inputText").put("text",
                status.toString())),
        )
    }

    private suspend fun select(source: PrivilegedSource, call: PhoneControlToolCall) {
        val initial = control.snapshot()
        val prompt = when (source) {
            PrivilegedSource.DISABLED -> {
                if (initial.privilegedSource != source) control.selectPrivilegedSource(source)
                return
            }
            PrivilegedSource.ADB -> {
                check(initial.supportsAdb) { "当前 Android 版本不支持本机无线 ADB" }
                if (initial.privilegedSource == source && initial.authorized) return
                PhoneControlPrompt.Adb
            }
            PrivilegedSource.SHIZUKU -> {
                if (initial.privilegedSource == source && initial.authorized && initial.privilege is PrivilegeStatus.Connected) return
                privilegePrompt(initial.privilege)
            }
        }
        check(confirm(call, prompt) == PhoneControlDecision.ACCEPT) { "用户拒绝了手机控制授权请求" }
        val current = control.snapshot()
        check(current.privilegedSource == initial.privilegedSource && current.authorized == initial.authorized) {
            "确认期间手机控制设置已变化，请重新发起请求"
        }
        if (prompt is PhoneControlPrompt.Shizuku) {
            // 重新核对授权的产品和身份；不能使用一次 shell 确认连接后来出现的 root 服务。
            check(privilegePrompt(current.privilege) == prompt) { "特权服务身份已变化，请重新确认" }
        }
        if (current.privilegedSource != source) control.selectPrivilegedSource(source)
        if (prompt is PhoneControlPrompt.Shizuku) {
            val privilege = control.snapshot().privilege
            check(privilegePrompt(privilege) == prompt) { "特权服务身份已变化，请重新确认" }
            if (privilege !is PrivilegeStatus.Connected) control.connectShizuku(prompt.identity)
        }
        val selected = control.snapshot()
        check(selected.privilegedSource == source && selected.authorized == current.authorized) {
            "连接期间手机控制设置已变化，请重新发起请求"
        }
        if (prompt is PhoneControlPrompt.Shizuku) {
            check(privilegePrompt(selected.privilege) == prompt) { "特权服务身份已变化，请重新确认" }
        }
        control.authorize(true)
    }

    private fun privilegePrompt(status: PrivilegeStatus): PhoneControlPrompt.Shizuku = when (status) {
        PrivilegeStatus.Unavailable -> error("没有检测到正在运行的 Shizuku/Sui 服务")
        is PrivilegeStatus.Unsupported -> error("检测到的 Shizuku 版本过旧")
        is PrivilegeStatus.PermissionRequired -> PhoneControlPrompt.Shizuku(status.source, status.identity)
        is PrivilegeStatus.Disconnected -> PhoneControlPrompt.Shizuku(status.source, status.identity)
        is PrivilegeStatus.Connected -> PhoneControlPrompt.Shizuku(status.source, status.identity)
    }

    private fun singleArgument(arguments: JSONObject, name: String): String {
        val value = arguments.opt(name)
        require(arguments.length() == 1 && value is String) { "只接受字符串参数 $name" }
        return value
    }

    private fun requiredScopeId(params: JSONObject, name: String, message: String): String =
        requireNotNull((params.opt(name) as? String)?.takeIf(String::isNotBlank)) { message }

    private fun tool(name: String, description: String, parameter: String? = null, schema: JSONObject? = null) =
        JSONObject().put("type", "function").put("name", name).put("description", description)
            .put("deferLoading", false)
            .put("inputSchema", JSONObject().put("type", "object").put("additionalProperties", false)
                .put("properties", JSONObject().also { if (parameter != null) it.put(parameter, requireNotNull(schema)) })
                .put("required", JSONArray(listOfNotNull(parameter))))

    companion object {
        const val NAMESPACE = "phone_control"
        private val PAIRING_CODE = Regex("[0-9]{6}")

        fun parsePrivilegedSource(value: String?): PrivilegedSource = when (value) {
            "disabled" -> PrivilegedSource.DISABLED
            "adb" -> PrivilegedSource.ADB
            "shizuku" -> PrivilegedSource.SHIZUKU
            else -> throw IllegalArgumentException("不支持的手机控制权限来源")
        }
    }
}
