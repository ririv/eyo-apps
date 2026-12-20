package com.ririv.infinity.runtimeprovider.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.androidipc.IRuntimeWaylandProvider
import com.ririv.infinity.runtimeprovider.androidipc.IWaylandClientChannelSource
import com.ririv.infinity.runtimeprovider.androidipc.RUNTIME_PROVIDER_WAYLAND_SERVICE_ACTION
import kotlinx.coroutines.CompletableDeferred

fun interface RuntimeProviderWaylandChannelSource {
    fun openClientChannel(threadId: String): ParcelFileDescriptor
}

fun interface RuntimeProviderWaylandConnectionObserver {
    fun onDisconnected(reason: String)
}

/** Registers the host compositor channel source with one external Runtime Provider. */
internal class RuntimeProviderWaylandConnection(
    context: Context,
    private val component: ComponentName,
    channelSource: RuntimeProviderWaylandChannelSource,
    private val observer: RuntimeProviderWaylandConnectionObserver,
) : AutoCloseable {
    private val applicationContext = context.applicationContext
    private val stateLock = Any()
    private var state: State = State.Disconnected
    private val source = object : IWaylandClientChannelSource.Stub() {
        override fun openClientChannel(threadId: String): ParcelFileDescriptor =
            channelSource.openClientChannel(threadId)
    }

    suspend fun connect() {
        val binding = synchronized(stateLock) {
            when (val current = state) {
                State.Disconnected -> {
                    val connected = CompletableDeferred<Unit>()
                    val connection = ProviderServiceConnection(connected)
                    val created = State.Binding(connection, connected)
                    state = created
                    val bound = applicationContext.bindService(
                        Intent(RUNTIME_PROVIDER_WAYLAND_SERVICE_ACTION).setComponent(component),
                        connection,
                        Context.BIND_AUTO_CREATE,
                    )
                    if (!bound) {
                        state = State.Disconnected
                        throw IllegalStateException(
                            "无法绑定 Runtime Provider Wayland 服务：${component.flattenToShortString()}",
                        )
                    }
                    created
                }
                is State.Binding -> current
                is State.Connected -> return
                State.Closed -> throw IllegalStateException("Runtime Provider Wayland 连接已经关闭")
            }
        }
        binding.connected.await()
    }

    override fun close() {
        val resources = synchronized(stateLock) {
            when (val current = state) {
                State.Disconnected -> null
                is State.Binding -> Resources(current.connection, null, current.connected)
                is State.Connected -> Resources(current.connection, current.provider, null)
                State.Closed -> return
            }.also { state = State.Closed }
        }
        resources?.pending?.completeExceptionally(
            IllegalStateException("Runtime Provider Wayland 连接已经关闭"),
        )
        try {
            runCatching { resources?.provider?.detachClientChannelSource(source) }
        } finally {
            if (resources != null) applicationContext.unbindService(resources.connection)
        }
    }

    private fun disconnect(connection: ServiceConnection, reason: String) {
        val resources = synchronized(stateLock) {
            when (val current = state) {
                is State.Binding -> if (current.connection === connection) {
                    state = State.Disconnected
                    Resources(current.connection, null, current.connected)
                } else null
                is State.Connected -> if (current.connection === connection) {
                    state = State.Disconnected
                    Resources(current.connection, current.provider, null)
                } else null
                State.Disconnected,
                State.Closed -> null
            }
        }
        if (resources != null) {
            resources.pending?.completeExceptionally(IllegalStateException(reason))
            try {
                runCatching { applicationContext.unbindService(resources.connection) }
            } finally {
                observer.onDisconnected(reason)
            }
        }
    }

    private inner class ProviderServiceConnection(
        private val connected: CompletableDeferred<Unit>,
    ) : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val provider = IRuntimeWaylandProvider.Stub.asInterface(binder)
            try {
                provider.attachClientChannelSource(source)
                val accepted = synchronized(stateLock) {
                    val current = state
                    if (current is State.Binding && current.connection === this) {
                        state = State.Connected(this, provider)
                        connected.complete(Unit)
                        true
                    } else {
                        false
                    }
                }
                if (!accepted) runCatching { provider.detachClientChannelSource(source) }
            } catch (error: Exception) {
                disconnect(
                    this,
                    "Runtime Provider 无法注册 Wayland 通道：${name.flattenToShortString()}（${error.message}）",
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            disconnect(this, "Runtime Provider Wayland 连接已断开：${name.flattenToShortString()}")
        }

        override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)

        override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
    }

    private data class Resources(
        val connection: ServiceConnection,
        val provider: IRuntimeWaylandProvider?,
        val pending: CompletableDeferred<Unit>?,
    )

    private sealed interface State {
        data object Disconnected : State

        data class Binding(
            val connection: ServiceConnection,
            val connected: CompletableDeferred<Unit>,
        ) : State

        data class Connected(
            val connection: ServiceConnection,
            val provider: IRuntimeWaylandProvider,
        ) : State

        data object Closed : State
    }
}
