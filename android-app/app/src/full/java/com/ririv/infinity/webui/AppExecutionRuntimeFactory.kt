package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.WaylandClientChannel
import com.ririv.infinity.nativecli.CliEnvContribution
import com.ririv.infinity.nativecli.NativeCliRegistry
import com.ririv.infinity.nativecli.runtime.AndroidRuntimeBundlePlugin
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.LocalProcessExecution

internal fun createAppExecutionRuntime(
    context: Context,
    requestPermission: suspend (String) -> Boolean,
    agentViewportViewModel: AgentViewportViewModel,
): AppExecutionRuntime = EmbeddedAppExecutionRuntime(
    context.applicationContext,
    requestPermission,
    agentViewportViewModel,
)

private class EmbeddedAppExecutionRuntime(
    private val context: Context,
    requestPermission: suspend (String) -> Boolean,
    private val agentViewportViewModel: AgentViewportViewModel,
) : AppExecutionRuntime {
    override val localProcessExecution = LocalProcessExecution.ENABLED
    private val externalProviders = AndroidExecutionProviders(context, requestPermission, agentViewportViewModel)

    override suspend fun prepareEnvironment(): AppRuntimeEnvironment {
        val environment = NativeCliRegistry.installAll(context, AndroidRuntimeBundlePlugin)
        return AppRuntimeEnvironment(
            environment.contributions.map { contribution ->
                when (contribution) {
                    is CliEnvContribution.Set -> AppRuntimeEnvironmentContribution.Set(
                        name = contribution.name,
                        value = contribution.value,
                    )
                    is CliEnvContribution.PrependPath ->
                        AppRuntimeEnvironmentContribution.PrependPath(
                            name = contribution.name,
                            entries = contribution.entries,
                        )
                }
            },
        )
    }

    override fun acquireLocalWaylandSocket(threadId: AgentViewportThreadId): Int? =
        when (
            val channel = agentViewportViewModel.openWaylandClientChannel(
                threadId,
                LOCAL_WAYLAND_SESSION_READY_TIMEOUT_MILLIS,
            )
        ) {
            WaylandClientChannel.NoSession -> null
            is WaylandClientChannel.Connected -> channel.descriptor.detachFd()
        }

    override fun createExecutionProviderAccess(engine: CodexEngine) = externalProviders.access(engine)

    override fun createExecutionDiscovery() = externalProviders.discovery()

    private companion object {
        const val LOCAL_WAYLAND_SESSION_READY_TIMEOUT_MILLIS = 5_000L
    }
}
