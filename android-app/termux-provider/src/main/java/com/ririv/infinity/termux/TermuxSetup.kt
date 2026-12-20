package com.ririv.infinity.termux

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface TermuxSetupAccess {
    fun isInstalled(): Boolean
    suspend fun verify(): Boolean
    fun launchIntent(): Intent?
}

/** 设置页引导用户完成 Termux 集成所需的检测；不参与实际的命令执行。 */
internal class TermuxSetup(context: Context) : TermuxSetupAccess {
    private val context = context.applicationContext
    private val client = TermuxRunCommandClient(context)

    override fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * 实际运行一条空命令。RUN_COMMAND 权限只说明 Android 允许发起请求，
     * Termux 侧是否开启 allow-external-apps 只能通过命令能否返回来确认。
     * 返回连通结果；错误细节只进日志，不交给设置页。
     */
    override suspend fun verify(): Boolean = withContext(Dispatchers.IO) {
        val failure = try {
            val result = client.execute(
                executable = "${TermuxEnvironmentPaths.PREFIX}/bin/true",
                arguments = emptyList(),
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = VERIFY_TIMEOUT_SECONDS,
            )
            if (result.exitCode == 0) null else result.stderr.trim().ifEmpty { "退出码 ${result.exitCode}" }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            error.message ?: "Termux 连通检测失败"
        }
        if (failure != null) Log.w(TAG, "Termux 连通检测失败：$failure")
        failure == null
    }

    override fun launchIntent(): Intent? = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        private const val TAG = "TermuxIntegration"
        // 未开启 allow-external-apps 时 Termux 不会回调，只能等超时；设置页里不宜让用户等太久。
        private const val VERIFY_TIMEOUT_SECONDS = 8L
    }
}
