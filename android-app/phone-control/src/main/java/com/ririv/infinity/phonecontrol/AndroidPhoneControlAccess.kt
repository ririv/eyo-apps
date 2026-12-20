package com.ririv.infinity.phonecontrol

import android.app.KeyguardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.ririv.infinity.LocalAdbViewModel
import com.ririv.infinity.LocalAdbViewModel.PrivilegedSource
import com.ririv.infinity.accessibility.PhoneAccessibilityService
import com.ririv.infinity.androidprivilege.PrivilegeIdentity
import com.ririv.infinity.androidprivilege.PrivilegeSource
import com.ririv.infinity.androidprivilege.PrivilegeStatus
import com.ririv.infinity.localadb.AdbCapabilityState
import com.ririv.infinity.localadb.AdbRecoveryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 设置页和 Agent 工具共用的 Android 手机控制状态与操作。 */
class AndroidPhoneControlAccess(
    private val context: Context,
    private val control: LocalAdbViewModel,
    private val secondaryDisplay: (String) -> SecondaryDisplay,
) : PhoneControlAccess {
    override fun snapshot() = PhoneControlSnapshot(
        control.privilegedSource, control.authorized, control.supportsLocalAdb, control.shizuku.status(),
    )

    override suspend fun authorize(authorized: Boolean) =
        withContext(Dispatchers.Main.immediate) { control.authorize(authorized) }

    override suspend fun selectPrivilegedSource(source: PrivilegedSource) =
        withContext(Dispatchers.Main.immediate) { control.selectPrivilegedSource(source) }

    suspend fun setAccessibilityEnabled(enabled: Boolean) =
        withContext(Dispatchers.Main.immediate) { control.setAccessibilityEnabled(enabled) }

    override suspend fun pairAdb(code: String) =
        withContext(Dispatchers.Main.immediate) { control.recovery.pair(code) }

    override suspend fun connectShizuku(identity: PrivilegeIdentity) {
        check(control.privilegedSource == PrivilegedSource.SHIZUKU) { "请先选择 Shizuku/Sui 作为权限来源" }
        control.shizuku.connect(identity)
    }

    fun disconnectShizuku() = control.shizuku.disconnect()

    override fun channels() = PhoneChannels(
        snapshot(), control.accessibilityEnabled, PhoneAccessibilityService.availability(context), control.adbStatus(),
    )

    fun status() = channels().diagnostics()

    override fun deviceState(threadId: String): PhoneDeviceState {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val power = when (display?.state) {
            null -> ScreenPower.UNAVAILABLE
            Display.STATE_ON -> ScreenPower.ON
            else -> ScreenPower.OFF
        }
        return PhoneDeviceState(context.getSystemService(KeyguardManager::class.java).isKeyguardLocked,
            power, secondaryDisplay(threadId))
    }
}

data class PhoneChannels(
    val control: PhoneControlSnapshot,
    val accessibilityEnabled: Boolean,
    val accessibility: PhoneAccessibilityService.Availability,
    val adb: AdbCapabilityState,
) {
    fun diagnostics(): JSONObject {
        return JSONObject()
            .put("authorized", control.authorized)
            .put("services", services())
            .put("privilegedSource", control.privilegedSource.name.lowercase())
            .put("accessibilityEnabled", accessibilityEnabled)
            .put("adb", adbStatus())
            .put("shizuku", shizukuStatus())
            .put("accessibility", JSONObject().put("type", accessibility.id))
    }

    /** 分别报告无障碍与所选特权来源的连通状态；authorized 是独立总开关。 */
    private fun services(): JSONArray {
        val services = JSONArray()
        if (accessibilityEnabled && accessibility == PhoneAccessibilityService.Availability.CONNECTED)
            services.put("accessibility")
        when (control.privilegedSource) {
            PrivilegedSource.DISABLED -> Unit
            PrivilegedSource.ADB -> {
                if (adb is AdbCapabilityState.Enabled && adb.connection is AdbRecoveryState.Connected) services.put("adb")
            }
            PrivilegedSource.SHIZUKU ->
                if (control.privilege is PrivilegeStatus.Connected) services.put("shizuku")
        }
        return services
    }

    private fun adbStatus(): JSONObject {
        if (!control.supportsAdb) return JSONObject().put("type", "unsupported")
        return when (val value = adb) {
            AdbCapabilityState.Disabled -> JSONObject().put("type", "inactive")
            is AdbCapabilityState.Enabled -> JSONObject().put("type", "active").put("connection", connectionStatus(value.connection))
        }
    }

    private fun connectionStatus(value: AdbRecoveryState): JSONObject = when (value) {
        AdbRecoveryState.Disconnected -> JSONObject().put("type", "disconnected")
        AdbRecoveryState.Discovering -> JSONObject().put("type", "discovering")
        AdbRecoveryState.WaitingForWireless -> JSONObject().put("type", "waitingForWireless")
        AdbRecoveryState.PairingRequired -> JSONObject().put("type", "pairingRequired")
        is AdbRecoveryState.Connecting -> JSONObject().put("type", "connecting").put("port", value.port)
        is AdbRecoveryState.Connected -> JSONObject().put("type", "connected").put("port", value.port)
        is AdbRecoveryState.Failed -> JSONObject().put("type", "failed").put("message", value.message)
    }

    private fun shizukuStatus(): JSONObject = when (val status = control.privilege) {
        PrivilegeStatus.Unavailable -> JSONObject().put("type", "unavailable")
        is PrivilegeStatus.Unsupported -> JSONObject().put("type", "unsupported").put("version", status.version)
        is PrivilegeStatus.PermissionRequired -> privilege("permissionRequired", status.source, status.identity)
        is PrivilegeStatus.Disconnected -> privilege("disconnected", status.source, status.identity)
        is PrivilegeStatus.Connected -> privilege("connected", status.source, status.identity)
    }

    private fun privilege(type: String, source: PrivilegeSource, identity: PrivilegeIdentity) = JSONObject()
        .put("type", type).put("source", if (source == PrivilegeSource.SUI) "sui" else "shizuku")
        .put("identity", identityName(identity))

    private fun identityName(identity: PrivilegeIdentity) = if (identity == PrivilegeIdentity.ROOT) "root" else "shell"
}
