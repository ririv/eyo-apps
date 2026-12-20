package com.ririv.infinity.runtimeprovider.app

import com.ririv.infinity.prefixruntime.InstalledPrefixRuntime
import java.io.File

/** 为一个独立 Prefix Runtime 建立可选的 D-Bus session，供 AT-SPI 按需激活。 */
internal class RuntimeProviderAccessibilitySession private constructor(
    private val daemon: Process,
    val address: String,
) : AutoCloseable {
    override fun close() {
        daemon.destroy()
        if (daemon.isAlive) daemon.destroyForcibly()
    }

    companion object {
        fun start(
            runtime: InstalledPrefixRuntime,
            home: File,
            runtimeDirectory: File,
        ): RuntimeProviderAccessibilitySession? {
            val dbusDaemon = runtime.prefix.resolve("bin/dbus-daemon")
            val atSpiLauncher = runtime.prefix.resolve("libexec/at-spi-bus-launcher")
            if (!dbusDaemon.isFile || !atSpiLauncher.isFile) return null

            val daemon = ProcessBuilder(
                dbusDaemon.absolutePath,
                "--session",
                "--nofork",
                "--print-address=1",
                "--print-pid=1",
            ).apply {
                directory(runtime.prefix)
                environment()["HOME"] = home.absolutePath
                environment()["XDG_RUNTIME_DIR"] = runtimeDirectory.absolutePath
                redirectErrorStream(true)
            }.start()
            try {
                val output = daemon.inputStream.bufferedReader()
                val address = requireNotNull(output.readLine()) {
                    "D-Bus session 未返回地址"
                }.trim()
                require(address.isNotEmpty()) { "D-Bus session 返回空地址" }
                requireNotNull(output.readLine()) {
                    "D-Bus session 未返回进程号"
                }
                return RuntimeProviderAccessibilitySession(daemon, address)
            } catch (error: Throwable) {
                daemon.destroyForcibly()
                throw IllegalStateException("无法启动 Runtime Provider 的 D-Bus session", error)
            }
        }
    }
}
