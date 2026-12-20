package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.LocalProcessExecution

internal fun createAppExecutionRuntime(
    context: Context,
    requestPermission: suspend (String) -> Boolean,
    agentViewportViewModel: AgentViewportViewModel,
): AppExecutionRuntime = PlayAppExecutionRuntime(
    AndroidExecutionProviders(context, requestPermission, agentViewportViewModel),
)

private class PlayAppExecutionRuntime(
    private val externalProviders: AndroidExecutionProviders,
) : AppExecutionRuntime {
    // 本机进程可使用 Android 系统命令；不安装完整版的随包 CLI。
    override val localProcessExecution = LocalProcessExecution.ENABLED

    override suspend fun prepareEnvironment(): AppRuntimeEnvironment =
        AppRuntimeEnvironment(contributions = emptyList())

    override fun acquireLocalWaylandSocket(threadId: AgentViewportThreadId): Int? = null

    override fun createExecutionProviderAccess(engine: CodexEngine) = externalProviders.access(engine)

    override fun createExecutionDiscovery() = externalProviders.discovery()

}
