package com.ririv.infinity.runtimeprovider.app

import com.ririv.infinity.prefixruntime.PrefixRuntimeInstaller
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDisplayTarget
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

/** Installs the X11 Chromium release inside the Provider's private component directory. */
internal class RuntimeProviderChromium(private val installRoot: File) {
    @Synchronized
    fun install(request: RuntimeProviderRequest.ChromiumInstall): RuntimeProviderCallResult {
        val uri = URI(request.url)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null) {
            "Chromium 下载地址必须是直接的 HTTPS 归档地址"
        }
        val installedExecutable = executable(request.sha256)
        if (!installedExecutable.isFile || !installedExecutable.canExecute()) {
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                val status = connection.responseCode
                check(status == HttpURLConnection.HTTP_OK) { "Chromium 下载失败，HTTP $status" }
                connection.inputStream.use { archive ->
                    PrefixRuntimeInstaller.installComponent(
                        archive = archive,
                        expectedSha256 = request.sha256,
                        installRoot = installRoot,
                        requiredExecutable = EXECUTABLE,
                    )
                }
            } finally {
                connection.disconnect()
            }
        }
        selectInstalled(request.sha256)
        return RuntimeProviderCallResult.Success(JSONObject().put("sha256", request.sha256).toString())
    }

    fun requireExecutable(target: RuntimeProviderDisplayTarget.ChromiumX11): File =
        executable(target.sha256).also {
            require(it.isFile && it.canExecute()) {
                "请先通过 chromium.install 安装 ${target.sha256} 对应的 X11 版 Chromium"
            }
        }

    private fun executable(sha256: String): File = installRoot.resolve("$sha256/prefix/$EXECUTABLE")

    private fun selectInstalled(sha256: String) {
        val selected = installRoot.resolve("active-sha256").toPath()
        val staging = Files.createTempFile(installRoot.toPath(), ".active-", ".tmp")
        try {
            staging.toFile().writeText(sha256)
            Files.move(staging, selected, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    private companion object {
        private const val EXECUTABLE = "lib/chromium-x11/chrome"
    }
}
