package com.ririv.infinity.runtimeprovider.app

import android.system.Os
import android.system.OsConstants
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDisplayTarget
import java.io.File

/** Configures an explicit X11 session using the Provider's installed graphics runtime. */
internal class RuntimeProviderVirgl(
    private val sessions: File,
    private val chromium: RuntimeProviderChromium,
) {
    fun configure(
        builder: ProcessBuilder,
        prefix: File,
        client: File,
        arguments: List<String>,
    ) {
        val runtime = prefix.resolve("opt/infinity/virgl")
        check(sessions.mkdirs() || sessions.isDirectory) { "无法创建图形会话目录：$sessions" }
        Os.chmod(sessions.absolutePath, OsConstants.S_IRWXU)
        val environment = builder.environment()
        environment["PATH"] = listOfNotNull(
            runtime.resolve("bin").absolutePath,
            environment["PATH"]?.takeIf(String::isNotEmpty),
        ).joinToString(File.pathSeparator)
        environment["FONTCONFIG_FILE"] = runtime.resolve("etc/fonts/fonts.conf").absolutePath
        environment["XDG_CACHE_HOME"] = sessions.absolutePath
        builder.command(
            launcherCommand(runtime) + listOf("--", client.absolutePath) + arguments,
        )
    }

    fun configureChromium(
        builder: ProcessBuilder,
        prefix: File,
        target: RuntimeProviderDisplayTarget.ChromiumX11,
        arguments: List<String>,
    ) {
        val executable = chromium.requireExecutable(target)
        builder.command(
            launcherCommand(prefix.resolve("opt/infinity/virgl")) +
                listOf("--chromium", executable.absolutePath) + arguments,
        )
    }

    private fun launcherCommand(runtime: File): List<String> {
        val launcher = runtime.resolve("bin/infinity-virgl-launcher")
        require(launcher.isFile && launcher.canExecute()) { "Provider 缺少可执行的 VirGL 启动器：$launcher" }
        return listOf(launcher.absolutePath, runtime.absolutePath, sessions.absolutePath)
    }
}
