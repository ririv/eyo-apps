package com.ririv.infinity.termux

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal data class TermuxCommandResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val stdoutTruncated: Boolean,
    val stderrTruncated: Boolean,
)

/** Implements Termux's public RUN_COMMAND transport independently from process streaming. */
internal class TermuxRunCommandClient(
    context: Context,
) {
    private val context = context.applicationContext

    fun isAvailable(): Boolean = context.packageManager.resolveService(
        commandIntent(),
        PackageManager.MATCH_ALL,
    ) != null

    fun packageVersion(): String {
        val info = context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        return requireNotNull(info.versionName) { "Termux 未返回版本号" }
    }

    fun execute(
        executable: String,
        arguments: List<String>,
        workingDirectory: String,
        timeoutSeconds: Long,
    ): TermuxCommandResult {
        check(isAvailable()) { "Termux 未安装或 RUN_COMMAND 服务不可用" }
        val pendingResult = TermuxCommandResultRegistry.register()
        val callbackIntent = Intent(context, TermuxCommandResultReceiver::class.java)
            .putExtra(TermuxCommandResultReceiver.EXTRA_REQUEST_ID, pendingResult.requestId)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            pendingResult.requestId,
            callbackIntent,
            PendingIntent.FLAG_ONE_SHOT or mutablePendingIntentFlag(),
        )
        val command = commandIntent()
            .putExtra(EXTRA_COMMAND_PATH, executable)
            .putExtra(EXTRA_COMMAND_ARGUMENTS, arguments.toTypedArray())
            .putExtra(EXTRA_COMMAND_WORKDIR, workingDirectory)
            .putExtra(EXTRA_COMMAND_BACKGROUND, true)
            .putExtra(EXTRA_COMMAND_PENDING_INTENT, pendingIntent)

        try {
            val component = try {
                // RUN_COMMAND 的服务本身会按请求处理后台命令；这里使用普通启动，
                // 避免 Android 将跨应用的前台服务启动判定为后台 FGS 启动而直接拒绝。
                context.startService(command)
            } catch (error: IllegalStateException) {
                throw IllegalStateException(TERMUX_START_BLOCKED_MESSAGE, error)
            }
            checkNotNull(component) { TERMUX_START_BLOCKED_MESSAGE }
            val resultIntent = try {
                pendingResult.future.get(timeoutSeconds, TimeUnit.SECONDS)
            } catch (_: TimeoutException) {
                throw IllegalStateException(
                    "等待 Termux 命令结果超时；请确认 Termux 已启用 allow-external-apps=true",
                )
            }
            return parseResult(resultIntent)
        } catch (error: SecurityException) {
            throw IllegalStateException("未获得 Termux RUN_COMMAND 权限", error)
        } finally {
            TermuxCommandResultRegistry.cancel(pendingResult.requestId)
            pendingIntent.cancel()
        }
    }

    private fun parseResult(intent: Intent): TermuxCommandResult {
        val bundle = requireNotNull(intent.getBundleExtra(EXTRA_RESULT_BUNDLE)) {
            "Termux 返回结果缺少 result Bundle"
        }
        val protocolError = bundle.getInt(RESULT_ERROR_CODE, Activity.RESULT_OK)
        if (protocolError != Activity.RESULT_OK) {
            val message = bundle.getString(RESULT_ERROR_MESSAGE)
                ?.takeIf(String::isNotBlank)
                ?: "未知错误"
            throw IllegalStateException("Termux RUN_COMMAND 失败（$protocolError）：$message")
        }
        val stdout = bundle.getString(RESULT_STDOUT).orEmpty()
        val stderr = bundle.getString(RESULT_STDERR).orEmpty()
        return TermuxCommandResult(
            stdout = stdout,
            stderr = stderr,
            exitCode = bundle.getInt(RESULT_EXIT_CODE),
            stdoutTruncated = originalLength(bundle, RESULT_STDOUT_ORIGINAL_LENGTH) > stdout.length,
            stderrTruncated = originalLength(bundle, RESULT_STDERR_ORIGINAL_LENGTH) > stderr.length,
        )
    }

    private fun originalLength(bundle: android.os.Bundle, name: String): Int =
        bundle.getString(name)?.toIntOrNull() ?: 0

    private fun commandIntent(): Intent = Intent(ACTION_RUN_COMMAND)
        .setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)

    private fun mutablePendingIntentFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

    private companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
        const val EXTRA_COMMAND_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        const val EXTRA_COMMAND_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        const val EXTRA_COMMAND_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        const val EXTRA_COMMAND_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
        const val EXTRA_RESULT_BUNDLE = "result"
        const val RESULT_STDOUT = "stdout"
        const val RESULT_STDOUT_ORIGINAL_LENGTH = "stdout_original_length"
        const val RESULT_STDERR = "stderr"
        const val RESULT_STDERR_ORIGINAL_LENGTH = "stderr_original_length"
        const val RESULT_EXIT_CODE = "exitCode"
        const val RESULT_ERROR_CODE = "err"
        const val RESULT_ERROR_MESSAGE = "errmsg"
        const val TERMUX_START_BLOCKED_MESSAGE =
            "系统阻止启动 Termux 服务；请先打开一次 Termux，或允许 Termux 被关联启动"
    }
}
