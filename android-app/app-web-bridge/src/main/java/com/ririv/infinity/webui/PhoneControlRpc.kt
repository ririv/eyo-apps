package com.ririv.infinity.webui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.ririv.infinity.androidprivilege.PrivilegeIdentity
import com.ririv.infinity.phonecontrol.AndroidPhoneControlAccess
import com.ririv.infinity.phonecontrol.PhoneControlHistory
import com.ririv.infinity.phonecontrol.PhoneControlTools
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** 手机控制设置页的协议适配；不处理 Agent 工具调用。 */
class PhoneControlRpc(
    private val context: Context,
    private val control: AndroidPhoneControlAccess,
    private val history: PhoneControlHistory,
) {
    suspend fun handle(method: String, params: JSONObject?, id: Any?): String? {
        if (!method.startsWith(PREFIX)) return null
        return try {
            when (method.removePrefix(PREFIX)) {
                "status" -> Unit
                "history/list" -> {
                    val beforeId = when (val value = params?.opt("beforeId")) {
                        null, JSONObject.NULL -> null
                        is Int -> value.toLong()
                        is Long -> value
                        else -> throw IllegalArgumentException("手机操控记录游标无效")
                    }
                    return createResponse(id, history.list(beforeId))
                }
                "history/setEnabled" -> {
                    val enabled = params?.opt("enabled")
                    require(enabled is Boolean) { "缺少记录开关值" }
                    return createResponse(id, history.setEnabled(enabled))
                }
                "history/clear" -> return createResponse(id, history.clear())
                "authorize" -> {
                    val value = params?.opt("authorized")
                    require(value is Boolean) { "缺少授权值" }
                    control.authorize(value)
                }
                "select" -> {
                    control.selectPrivilegedSource(PhoneControlTools.parsePrivilegedSource(params?.optString("source")))
                }
                "accessibility/setEnabled" -> {
                    val value = params?.opt("enabled")
                    require(params != null && params.length() == 1 && value is Boolean) { "必须明确指定是否启用无障碍" }
                    control.setAccessibilityEnabled(value)
                }
                "adb/pair" -> {
                    require(params != null && params.length() == 1 && params.has("code")) { "配对只接受六位配对码" }
                    control.pairAdb(requireNotNull(requiredStringParam(params, "code")) { "缺少配对码" })
                }
                "adb/openSettings" -> context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                "adb/openDeviceInfo" -> try {
                    context.startActivity(
                        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: ActivityNotFoundException) {
                    return createErrorResponse(id, -32004, "系统未提供设备信息页面")
                }
                "shizuku/connect" -> {
                    control.connectShizuku(when (params?.optString("consent")) {
                        "shell" -> PrivilegeIdentity.SHELL
                        "root" -> PrivilegeIdentity.ROOT
                        else -> throw IllegalArgumentException("必须明确确认 shell 或 root 身份")
                    })
                }
                "shizuku/disconnect" -> control.disconnectShizuku()
                else -> return createErrorResponse(id, -32601, "不支持的手机控制操作")
            }
            createResponse(id, control.status())
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalArgumentException) {
            createErrorResponse(id, -32602, error.message ?: "手机控制参数无效")
        } catch (error: Exception) {
            // 不记录配对码、身份或命令输出。
            createErrorResponse(id, -32000, error.message ?: "手机控制操作失败")
        }
    }

    private companion object {
        const val PREFIX = "i-platform/phoneControl/"
    }
}
