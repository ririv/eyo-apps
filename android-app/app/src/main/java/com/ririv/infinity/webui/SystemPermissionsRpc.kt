package com.ririv.infinity.webui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.ririv.infinity.accessibility.PhoneAccessibilityService
import org.json.JSONArray
import org.json.JSONObject

/**
 * 设置页「系统权限」：汇总 App 需要的系统授权，并按权限类型弹出系统授权框或打开对应的系统设置页。
 * 授权结果由页面轮询 status 获得；从系统设置返回后无需额外回调。
 * Termux 的 RUN_COMMAND 还依赖 Termux 侧配置，归入执行环境的 Termux 集成，不在这里。
 */
internal class SystemPermissionsRpc(
    private val context: Context,
    private val grants: AndroidPermissionGrants,
) {
    private enum class Permission(val id: String) {
        FILES("files"),
        ACCESSIBILITY("accessibility"),
        OVERLAY("overlay"),
        NOTIFICATIONS("notifications"),
        BATTERY("battery"),
    }

    suspend fun handle(method: String, params: JSONObject?, id: Any?): String? {
        if (!method.startsWith(PREFIX)) return null
        return try {
            when (method.removePrefix(PREFIX)) {
                "status" -> Unit
                "grant" -> grant(permission(params?.optString("id")))
                else -> return createErrorResponse(id, -32601, "不支持的系统权限操作")
            }
            createResponse(id, status())
        } catch (error: IllegalArgumentException) {
            createErrorResponse(id, -32602, error.message ?: "系统权限参数无效")
        } catch (error: Exception) {
            createErrorResponse(id, -32000, error.message ?: "系统权限操作失败")
        }
    }

    private fun permission(id: String?): Permission =
        Permission.entries.firstOrNull { it.id == id } ?: throw IllegalArgumentException("未知的系统权限")

    private fun status(): JSONObject {
        val permissions = JSONArray()
        Permission.entries.forEach { permission ->
            permissions.put(state(permission).toJson().put("id", permission.id))
        }
        return JSONObject().put("permissions", permissions)
    }

    private fun state(permission: Permission): PermissionState = when (permission) {
        Permission.FILES -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) PermissionState.Granted else missingInSettings
        } else {
            grants.runtimeState(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        Permission.ACCESSIBILITY -> when {
            !PhoneAccessibilityService.supported(context) -> PermissionState.Unavailable
            PhoneAccessibilityService.isEnabled(context) -> PermissionState.Granted
            PhoneAccessibilityService.isRestricted(context) -> PermissionState.Missing(PermissionGrant.RESTRICTED)
            else -> missingInSettings
        }
        Permission.OVERLAY ->
            if (Settings.canDrawOverlays(context)) PermissionState.Granted else missingInSettings
        Permission.NOTIFICATIONS -> when {
            NotificationManagerCompat.from(context).areNotificationsEnabled() -> PermissionState.Granted
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                grants.runtimeState(Manifest.permission.POST_NOTIFICATIONS)
            // 13 以下没有运行时通知权限，被关闭时只能去系统通知设置里打开。
            else -> missingInSettings
        }
        Permission.BATTERY ->
            if (context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) {
                PermissionState.Granted
            } else {
                PermissionState.Missing(PermissionGrant.DIALOG)
            }
    }

    private suspend fun grant(permission: Permission) {
        val state = state(permission)
        if (state !is PermissionState.Missing) return
        when (permission) {
            Permission.FILES -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                openAllFilesAccessSettings()
            } else {
                grants.grantRuntime(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            Permission.ACCESSIBILITY ->
                if (state.grant == PermissionGrant.RESTRICTED) {
                    grants.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, grants.packageUri()))
                } else {
                    openAccessibilitySettings()
                }
            Permission.OVERLAY -> grants.open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, grants.packageUri()))
            Permission.NOTIFICATIONS ->
                if (state.grant == PermissionGrant.DIALOG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    grants.grantRuntime(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    grants.open(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                }
            Permission.BATTERY -> openBatteryOptimizationRequest()
        }
    }

    private suspend fun openAllFilesAccessSettings() {
        val direct = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, grants.packageUri())
        // 部分厂商系统没有按应用跳转的入口，退回到全部应用的列表。
        if (!grants.open(direct)) grants.open(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }

    private suspend fun openAccessibilitySettings() {
        // 系统设置支持按组件直达服务详情页，但该 action 未进入公开 SDK；不支持时退回无障碍总列表。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val direct = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, PhoneAccessibilityService.component(context).flattenToString())
            if (grants.open(direct)) return
        }
        grants.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    // Agent 需要长时间在后台运行，使用系统确认框请求加入电池优化白名单。
    @SuppressLint("BatteryLife")
    private suspend fun openBatteryOptimizationRequest() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, grants.packageUri())
        if (!grants.open(direct)) grants.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private companion object {
        const val PREFIX = "i-platform/systemPermissions/"
        val missingInSettings = PermissionState.Missing(PermissionGrant.SETTINGS)
    }
}
