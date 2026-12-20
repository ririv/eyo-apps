package com.ririv.infinity.ghosttywayland

import android.content.Context
import com.ririv.infinity.guibridge.GuiBridgeController
import com.ririv.infinity.guibridge.WaylandSessionId
import java.io.File

/**
 * Ghostty Wayland 控制器。
 *
 * 负责：
 * - 统一设置 Wayland/GTK 侧环境变量
 * - 暴露运行时根目录和可执行文件路径
 */
object GhosttyWaylandController {
    const val DEFAULT_APP_ID: String = "com.mitchellh.ghostty"
    val SESSION_ID = WaylandSessionId("ghostty")

    fun applyEnvironment(
        context: Context,
        environment: MutableMap<String, String>,
        appId: String = DEFAULT_APP_ID,
    ) {
        GuiBridgeController.applyWaylandClientEnvironment(context, SESSION_ID, environment)
        environment["XDG_SESSION_TYPE"] = "wayland"
        environment["GDK_BACKEND"] = "wayland"
        environment["GTK_USE_PORTAL"] = "0"
        environment["GHOSTTY_APP_ID"] = appId
    }

    fun runtimeRoot(context: Context): File =
        GhosttyWaylandRuntime.getRuntimeDir(context)

    fun executable(context: Context): File =
        GhosttyWaylandRuntime.getExecutable(context)
}
