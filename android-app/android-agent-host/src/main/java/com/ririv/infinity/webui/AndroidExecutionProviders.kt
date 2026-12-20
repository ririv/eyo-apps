package com.ririv.infinity.webui

import android.content.Context
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.WaylandClientChannel
import com.ririv.infinity.runtimeprovider.client.RuntimeProviderClient
import com.ririv.infinity.runtimeprovider.client.RuntimeProviderDescriptor
import com.ririv.infinity.runtimeprovider.client.RuntimeProviderDiscovery
import com.ririv.infinity.runtimeprovider.client.RuntimeProviderWaylandChannelSource
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.ExecutionProviderTransport

/** Compose the same external execution providers for both Android distributions. */
class AndroidExecutionProviders(
    context: Context,
    private val requestPermission: suspend (String) -> Boolean,
    private val viewport: AgentViewportViewModel,
) {
    private val context = context.applicationContext

    fun access(engine: CodexEngine): AppExecutionProviderAccess = CompositeExecutionProviderAccess(
        listOf(
            ExternalRuntimeProviderAccess(
                RuntimeProviderClient(
                    context = context,
                    streamAttacher = { environmentId, fd ->
                        engine.attachExecutionProvider(environmentId, ExecutionProviderTransport.OwnedFileDescriptor(fd))
                    },
                    waylandChannelSource = RuntimeProviderWaylandChannelSource { threadId ->
                        when (
                            val channel = viewport.openWaylandClientChannel(
                                AgentViewportThreadId(threadId), WAYLAND_SESSION_READY_TIMEOUT_MILLIS,
                            )
                        ) {
                            WaylandClientChannel.NoSession -> error("当前会话没有打开 Wayland 副屏：$threadId")
                            is WaylandClientChannel.Connected -> channel.descriptor
                        }
                    },
                ),
            ),
            TermuxExecutionProviderAccess(context, engine, requestPermission, viewport),
        ),
    )

    fun discovery(): uniffi.infinity_app_host.NativeExecutionDiscoveryCallback {
        val runtimeDiscovery = RuntimeProviderDiscovery(context)
        return AndroidExecutionDiscovery(
            listOf(
                { runtimeDiscovery.descriptors().map(RuntimeProviderDescriptor::toAppCandidate) },
                discoverTermuxFrom(context),
            ),
        )
    }

    private companion object {
        const val WAYLAND_SESSION_READY_TIMEOUT_MILLIS = 5_000L
    }
}

private class ExternalRuntimeProviderAccess(
    private val client: RuntimeProviderClient,
) : AppExecutionProviderAccess {
    override fun discover(): List<AppExecutionProviderCandidate> =
        client.discover().map(RuntimeProviderDescriptor::toAppCandidate)

    override suspend fun connect(providerId: String, trigger: ProviderConnection): AppExecutionProviderCandidate =
        client.connect(providerId).toAppCandidate()

    override fun close() = client.close()
}

private fun RuntimeProviderDescriptor.toAppCandidate() =
    AppExecutionProviderCandidate(id, displayName, environmentId)
