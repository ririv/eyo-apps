package com.ririv.infinity.webui

import android.content.SharedPreferences
import com.ririv.infinity.guibridge.WaylandTouchMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class WaylandInputPreferences(private val preferences: SharedPreferences) {
    private val writes = Mutex()
    private val state = MutableStateFlow(
        preferences.getString(ModeKey, null)?.let(::parseWaylandInputMode)
            ?: WaylandTouchMode.SIMULATED_TOUCHSCREEN,
    )
    val mode = state.asStateFlow()

    suspend fun read(): WaylandTouchMode = writes.withLock { mode.value }

    suspend fun select(mode: WaylandTouchMode): WaylandTouchMode = withContext(Dispatchers.IO) {
        writes.withLock {
            if (state.value != mode) {
                // 只发布已写盘的值，让当前副屏和下次启动使用同一份设置。
                check(preferences.edit().putString(ModeKey, mode.waylandInputWireValue).commit()) {
                    "无法保存 Wayland 输入模式"
                }
                state.value = mode
            }
            mode
        }
    }

    private companion object {
        const val ModeKey = "input-mode"
    }
}

internal val WaylandTouchMode.waylandInputWireValue: String
    get() = when (this) {
        WaylandTouchMode.SIMULATED_TOUCHSCREEN -> "simulatedTouchscreen"
        WaylandTouchMode.TRACKPAD -> "trackpad"
        WaylandTouchMode.DIRECT_TOUCH -> "directTouch"
    }

internal fun parseWaylandInputMode(value: String): WaylandTouchMode = when (value) {
    "simulatedTouchscreen" -> WaylandTouchMode.SIMULATED_TOUCHSCREEN
    "trackpad" -> WaylandTouchMode.TRACKPAD
    "directTouch" -> WaylandTouchMode.DIRECT_TOUCH
    else -> throw IllegalArgumentException("无效的 Wayland 输入模式")
}
