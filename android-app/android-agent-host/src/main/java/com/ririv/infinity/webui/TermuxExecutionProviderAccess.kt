package com.ririv.infinity.webui

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.termux.TermuxCommandPollOutcome
import com.ririv.infinity.termux.TermuxCommandPollRequest
import com.ririv.infinity.termux.TermuxCommandReleaseOutcome
import com.ririv.infinity.termux.TermuxCommandRequest
import com.ririv.infinity.termux.TermuxCommandStartOutcome
import com.ririv.infinity.termux.TermuxRuntime
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.PlatformCommandCallback
import uniffi.infinity_app_host.PlatformCommandEnvironmentConfiguration
import uniffi.infinity_app_host.PlatformCommandPollOutcome
import uniffi.infinity_app_host.PlatformCommandPollRequest
import uniffi.infinity_app_host.PlatformCommandRequest
import uniffi.infinity_app_host.PlatformCommandReleaseOutcome
import uniffi.infinity_app_host.PlatformCommandStartOutcome

/** 将已安装的 Termux 接入 Android 宿主执行环境。 */
internal class TermuxExecutionProviderAccess(
    context: Context,
    private val engine: CodexEngine,
    private val requestPermission: suspend (String) -> Boolean,
    agentViewportViewModel: AgentViewportViewModel,
) : AppExecutionProviderAccess {
    private val context = context.applicationContext
    private val runtime = TermuxRuntime(context, agentViewportViewModel)
    override fun discover(): List<AppExecutionProviderCandidate> =
        discoverTermux(context)

    override suspend fun connect(providerId: String, trigger: ProviderConnection): AppExecutionProviderCandidate {
        require(providerId == PROVIDER_ID) { "Termux Execution Provider 不存在：$providerId" }
        require(runtime.isAvailable()) { "Termux 未安装或 RUN_COMMAND 服务不可用" }
        check(termuxPermissionGranted(
            trigger,
            ContextCompat.checkSelfPermission(context, TermuxRuntime.RUN_COMMAND_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED,
            requestPermission,
        )) { "需要授予 Termux RUN_COMMAND 权限才能连接执行环境" }

        val probe = runtime.probe()
        check(probe.exitCode == 0) {
            val detail = probe.stderr.trim().ifEmpty { "退出码 ${probe.exitCode}" }
            "Termux 环境探测失败：$detail"
        }

        val environment = runtime.environment
        engine.attachPlatformCommandExecutionProvider(
            environmentId = ENVIRONMENT_ID,
            configuration = PlatformCommandEnvironmentConfiguration(
                shellName = environment.shellPath.substringAfterLast('/'),
                shellPath = environment.shellPath,
                cwd = environment.cwd,
                userHomeDir = environment.userHomeDir,
                tempDir = environment.tempDir,
                platformOs = "android",
                executorVersion = runtime.packageVersion(),
                inheritedEnvironment = emptyMap(),
                requiredEnvironment = environment.requiredEnvironment,
            ),
            callback = object : PlatformCommandCallback {
                override fun start(request: PlatformCommandRequest): PlatformCommandStartOutcome =
                    when (
                        val outcome = runtime.start(
                            TermuxCommandRequest(
                                processId = request.processId,
                                threadId = request.threadId,
                                argv = request.argv,
                                cwd = request.cwd,
                                environment = request.environment,
                            ),
                        )
                    ) {
                        TermuxCommandStartOutcome.Started -> PlatformCommandStartOutcome.Started
                        is TermuxCommandStartOutcome.Failed ->
                            PlatformCommandStartOutcome.Failed(outcome.message)
                    }

                override fun poll(request: PlatformCommandPollRequest): PlatformCommandPollOutcome =
                    when (
                        val outcome = runtime.poll(
                            TermuxCommandPollRequest(
                                processId = request.processId,
                                stdoutOffset = request.stdoutOffset,
                                stderrOffset = request.stderrOffset,
                            ),
                        )
                    ) {
                        is TermuxCommandPollOutcome.Running ->
                            PlatformCommandPollOutcome.Running(outcome.stdout, outcome.stderr)
                        is TermuxCommandPollOutcome.Completed ->
                            PlatformCommandPollOutcome.Completed(
                                outcome.stdout,
                                outcome.stderr,
                                outcome.exitCode,
                            )
                        is TermuxCommandPollOutcome.Failed ->
                            PlatformCommandPollOutcome.Failed(outcome.message)
                    }

                override fun release(processId: String): PlatformCommandReleaseOutcome =
                    when (val outcome = runtime.release(processId)) {
                        TermuxCommandReleaseOutcome.Released ->
                            PlatformCommandReleaseOutcome.Released
                        is TermuxCommandReleaseOutcome.Failed ->
                            PlatformCommandReleaseOutcome.Failed(outcome.message)
                    }
            },
        )
        return CANDIDATE
    }

    override fun close() {
        runtime.close()
    }

    companion object {
        fun discoverTermux(context: Context): List<AppExecutionProviderCandidate> =
            if (TermuxRuntime.canRunCommands(context)) listOf(CANDIDATE) else emptyList()

        const val PROVIDER_ID = "local:termux"
        const val ENVIRONMENT_ID = "local:termux"
        val CANDIDATE = AppExecutionProviderCandidate(
            id = PROVIDER_ID,
            displayName = "Termux",
            environmentId = ENVIRONMENT_ID,
        )
    }
}

// 启动只能复用已有授权；缺少权限时连探测命令也不发送。
internal suspend fun termuxPermissionGranted(
    trigger: ProviderConnection,
    granted: Boolean,
    request: suspend (String) -> Boolean,
): Boolean = granted || (trigger == ProviderConnection.ON_DEMAND && request(TermuxRuntime.RUN_COMMAND_PERMISSION))
