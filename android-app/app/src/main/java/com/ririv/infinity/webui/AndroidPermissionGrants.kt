package com.ririv.infinity.webui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 授权缺失时的处理方式。dialog：在 App 内弹出系统授权框；settings：只能跳到系统设置由用户手动开启；
 * restricted：系统拦截了侧载应用的授权，需先在应用信息里「允许受限设置」。
 */
internal enum class PermissionGrant(val id: String) { DIALOG("dialog"), SETTINGS("settings"), RESTRICTED("restricted") }

internal sealed interface PermissionState {
    data object Granted : PermissionState
    data object Unavailable : PermissionState
    data class Missing(val grant: PermissionGrant) : PermissionState
}

internal fun PermissionState.toJson(): JSONObject = when (this) {
    PermissionState.Granted -> JSONObject().put("state", "granted")
    PermissionState.Unavailable -> JSONObject().put("state", "unavailable")
    is PermissionState.Missing -> JSONObject().put("state", "missing").put("grant", grant.id)
}

/**
 * 设置页引导授权的公共能力：判断运行时权限还能否弹框、发起授权、打开系统设置页。
 * 需要 Activity 才能判断 rationale 并从当前界面跳转。
 */
internal class AndroidPermissionGrants(
    private val context: Context,
    private val requestPermission: suspend (String) -> Boolean,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun wasRequested(permission: String): Boolean = prefs.getBoolean(ASKED_PREFIX + permission, false)

    /** 运行时权限被拒绝且系统不再弹框时，只能去应用详情页手动开启。 */
    fun runtimeState(permission: String): PermissionState {
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
            return PermissionState.Granted
        }
        val asked = wasRequested(permission)
        val activity = context.findActivity()
        val canAsk = !asked || (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission))
        return PermissionState.Missing(if (canAsk) PermissionGrant.DIALOG else PermissionGrant.SETTINGS)
    }

    suspend fun grantRuntime(permission: String) {
        val state = runtimeState(permission)
        if (state !is PermissionState.Missing) return
        if (state.grant == PermissionGrant.SETTINGS) {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
            return
        }
        prefs.edit().putBoolean(ASKED_PREFIX + permission, true).apply()
        requestPermission(permission)
    }

    fun packageUri(): Uri = Uri.fromParts("package", context.packageName, null)

    suspend fun open(intent: Intent): Boolean = withContext(Dispatchers.Main.immediate) {
        val activity = context.findActivity()
        val target = if (activity == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent
        try {
            (activity ?: context).startActivity(target)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            // 部分厂商系统保留了入口但未导出（如 ColorOS 的无障碍详情页），交给调用方退回通用入口。
            false
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    private companion object {
        const val PREFS = "system-permissions"
        const val ASKED_PREFIX = "asked:"
    }
}
