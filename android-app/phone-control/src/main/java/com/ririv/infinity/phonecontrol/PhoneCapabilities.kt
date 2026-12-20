package com.ririv.infinity.phonecontrol

import com.ririv.infinity.LocalAdbViewModel.PrivilegedSource
import com.ririv.infinity.accessibility.PhoneAccessibilityService.Availability
import com.ririv.infinity.androidprivilege.PrivilegeSource
import com.ririv.infinity.androidprivilege.PrivilegeStatus
import com.ririv.infinity.localadb.AdbCapabilityState
import com.ririv.infinity.localadb.AdbRecoveryState
import org.json.JSONObject

enum class ScreenPower { ON, OFF, UNAVAILABLE }
enum class SecondaryDisplay { WINDOW_REQUIRED, CLOSED, UNBOUND, OPEN }
data class PhoneDeviceState(val locked: Boolean, val power: ScreenPower, val secondary: SecondaryDisplay)

private enum class Status(val id: String) {
    READY("ready"), DISABLED("disabled"), UNAUTHORIZED("authorizationRequired"),
    UNSUPPORTED("unsupported"), UNAVAILABLE("unavailable"), PERMISSION("permissionRequired"),
    CONNECTING("connecting"), DISCONNECTED("disconnected"), WIRELESS("waitingForWireless"),
    PAIRING("pairingRequired"), FAILED("failed"), LOCKED("locked"), SCREEN_OFF("screenOff"),
    WINDOW("windowRequired"), AVAILABLE("available"), OPEN("open"), NOT_OPEN("notOpen"),
}

private fun PhoneChannels.privilegedStatus(): Status {
    if (!control.authorized) return Status.UNAUTHORIZED
    return when (control.privilegedSource) {
        PrivilegedSource.DISABLED -> Status.DISABLED
        PrivilegedSource.ADB -> if (!control.supportsAdb) Status.UNSUPPORTED else when (
            (adb as? AdbCapabilityState.Enabled)?.connection
        ) {
            null, AdbRecoveryState.Disconnected -> Status.DISCONNECTED
            AdbRecoveryState.Discovering, is AdbRecoveryState.Connecting -> Status.CONNECTING
            AdbRecoveryState.WaitingForWireless -> Status.WIRELESS
            AdbRecoveryState.PairingRequired -> Status.PAIRING
            is AdbRecoveryState.Connected -> Status.READY
            is AdbRecoveryState.Failed -> Status.FAILED
        }
        PrivilegedSource.SHIZUKU -> when (control.privilege) {
            PrivilegeStatus.Unavailable -> Status.UNAVAILABLE
            is PrivilegeStatus.Unsupported -> Status.UNSUPPORTED
            is PrivilegeStatus.PermissionRequired -> Status.PERMISSION
            is PrivilegeStatus.Disconnected -> Status.DISCONNECTED
            is PrivilegeStatus.Connected -> Status.READY
        }
    }
}

private fun PhoneChannels.accessibilityStatus(): Status = when {
    !control.authorized -> Status.UNAUTHORIZED
    !accessibilityEnabled -> Status.DISABLED
    else -> when (accessibility) {
        Availability.UNSUPPORTED -> Status.UNSUPPORTED
        Availability.PERMISSION_REQUIRED -> Status.PERMISSION
        Availability.CONNECTING -> Status.CONNECTING
        Availability.CONNECTED -> Status.READY
    }
}

private fun PhoneDeviceState.primaryStatus(channel: Status): Status = when {
    channel != Status.READY -> channel
    locked -> Status.LOCKED
    power == ScreenPower.OFF -> Status.SCREEN_OFF
    power == ScreenPower.UNAVAILABLE -> Status.UNAVAILABLE
    else -> Status.READY
}

internal fun PhoneChannels.report(device: PhoneDeviceState): JSONObject {
    val shell = privilegedStatus()
    val service = accessibilityStatus()
    val source = when (control.privilegedSource) {
        PrivilegedSource.DISABLED -> "disabled"
        PrivilegedSource.ADB -> "adb"
        PrivilegedSource.SHIZUKU -> when (val privilege = control.privilege) {
            is PrivilegeStatus.Connected -> if (privilege.source == PrivilegeSource.SUI) "sui" else "shizuku"
            else -> "shizuku"
        }
    }
    val primary = device.primaryStatus(if (accessibilityEnabled) service else shell)
    val display = if (shell != Status.READY) shell else when (device.secondary) {
        SecondaryDisplay.WINDOW_REQUIRED -> Status.WINDOW
        SecondaryDisplay.CLOSED -> Status.AVAILABLE
        SecondaryDisplay.UNBOUND -> Status.CONNECTING
        SecondaryDisplay.OPEN -> Status.OPEN
    }
    // 副屏的控件树要求解锁和无障碍，普通副屏操作不受主屏亮灭影响。
    val displayTree = when {
        display == Status.AVAILABLE -> Status.NOT_OPEN
        display != Status.OPEN -> display
        device.locked -> Status.LOCKED
        else -> service
    }
    return diagnostics()
        .put("primaryScreen", JSONObject()
            .put("status", primary.id)
            .put("source", if (accessibilityEnabled) "accessibility" else source)
            .put("locked", device.locked)
            .put("power", device.power.name.lowercase())
            .put("uiTree", device.primaryStatus(service).id))
        .put("secondaryDisplay", JSONObject()
            .put("status", display.id).put("source", source).put("uiTree", displayTree.id))
        .put("androidShell", JSONObject().put("status", shell.id).put("source", source))
}
