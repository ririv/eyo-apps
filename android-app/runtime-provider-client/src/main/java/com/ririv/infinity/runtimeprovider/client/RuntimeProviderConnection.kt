package com.ririv.infinity.runtimeprovider.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.androidipc.IRuntimeProvider
import com.ririv.infinity.runtimeprovider.androidipc.RUNTIME_PROVIDER_ANDROID_SERVICE_ACTION
import kotlinx.coroutines.CompletableDeferred

interface RuntimeProviderConnectionObserver {
    fun onDisconnected(reason: String)
}

/** Opens one stream transport to an explicitly selected Android Runtime Provider. */
class RuntimeProviderConnection(
    context: Context,
    private val candidate: RuntimeProviderCandidate,
    private val observer: RuntimeProviderConnectionObserver,
) : AutoCloseable {
    private val applicationContext = context.applicationContext
    private val stateLock = Any()
    private var state: State = State.Disconnected

    suspend fun connect() {
        val binding = synchronized(stateLock) {
            when (val current = state) {
                State.Disconnected -> {
                    val channel = CompletableDeferred<ParcelFileDescriptor>()
                    val connection = ProviderServiceConnection(channel)
                    val created = State.Binding(connection, channel)
                    state = created
                    val bound = applicationContext.bindService(
                        Intent(RUNTIME_PROVIDER_ANDROID_SERVICE_ACTION)
                            .setComponent(candidate.component),
                        connection,
                        Context.BIND_AUTO_CREATE,
                    )
                    if (!bound) {
                        state = State.Disconnected
                        throw IllegalStateException(
                            "无法绑定 Runtime Provider：${candidate.component.flattenToShortString()}",
                        )
                    }
                    created
                }
                is State.Binding -> current
                is State.Connected,
                is State.Transferred -> return
                State.Closed -> throw IllegalStateException("Runtime Provider 连接已经关闭")
            }
        }
        binding.channel.await()
    }

    /** Transfers the connected stream endpoint to the Rust exec-server transport adapter. */
    fun takeChannel(): ParcelFileDescriptor = synchronized(stateLock) {
        when (val current = state) {
            is State.Connected -> {
                state = State.Transferred(current.connection)
                current.channel
            }
            State.Disconnected -> throw IllegalStateException("Runtime Provider 尚未连接")
            is State.Binding -> throw IllegalStateException("Runtime Provider 正在连接")
            is State.Transferred -> throw IllegalStateException("Runtime Provider 通道已经移交")
            State.Closed -> throw IllegalStateException("Runtime Provider 连接已经关闭")
        }
    }

    override fun close() {
        val resources = synchronized(stateLock) {
            when (val current = state) {
                State.Disconnected -> null
                is State.Binding -> Resources(current.connection, null, current.channel)
                is State.Connected -> Resources(current.connection, current.channel, null)
                is State.Transferred -> Resources(current.connection, null, null)
                State.Closed -> return
            }.also { state = State.Closed }
        }
        resources?.pendingChannel?.completeExceptionally(
            IllegalStateException("Runtime Provider 连接已经关闭"),
        )
        try {
            resources?.channel?.close()
        } finally {
            if (resources != null) applicationContext.unbindService(resources.connection)
        }
    }

    private fun disconnect(connection: ServiceConnection, reason: String) {
        val resources = synchronized(stateLock) {
            when (val current = state) {
                is State.Binding -> if (current.connection === connection) {
                    state = State.Disconnected
                    Resources(current.connection, null, current.channel)
                } else null
                is State.Connected -> if (current.connection === connection) {
                    state = State.Disconnected
                    Resources(current.connection, current.channel, null)
                } else null
                is State.Transferred -> if (current.connection === connection) {
                    state = State.Disconnected
                    Resources(current.connection, null, null)
                } else null
                State.Disconnected,
                State.Closed -> null
            }
        }
        if (resources != null) {
            resources.pendingChannel?.completeExceptionally(IllegalStateException(reason))
            try {
                resources.channel?.close()
            } finally {
                try {
                    applicationContext.unbindService(resources.connection)
                } finally {
                    observer.onDisconnected(reason)
                }
            }
        }
    }

    private inner class ProviderServiceConnection(
        private val channel: CompletableDeferred<ParcelFileDescriptor>,
    ) : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val provider = IRuntimeProvider.Stub.asInterface(binder)
            try {
                val openedChannel = requireNotNull(
                    provider.openChannel(),
                ) { "Runtime Provider 返回了空通道" }
                val accepted = synchronized(stateLock) {
                    val current = state
                    if (current is State.Binding && current.connection === this) {
                        state = State.Connected(this, openedChannel)
                        channel.complete(openedChannel)
                        true
                    } else {
                        false
                    }
                }
                if (!accepted) openedChannel.close()
            } catch (error: Exception) {
                disconnect(
                    this,
                    "Runtime Provider 无法打开通道：${name.flattenToShortString()}（${error.message}）",
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            val reason = "Runtime Provider 连接已断开：${name.flattenToShortString()}"
            disconnect(this, reason)
        }

        override fun onBindingDied(name: ComponentName) {
            onServiceDisconnected(name)
        }

        override fun onNullBinding(name: ComponentName) {
            onServiceDisconnected(name)
        }
    }

    private data class Resources(
        val connection: ServiceConnection,
        val channel: ParcelFileDescriptor?,
        val pendingChannel: CompletableDeferred<ParcelFileDescriptor>?,
    )

    private sealed interface State {
        data object Disconnected : State
        data class Binding(
            val connection: ServiceConnection,
            val channel: CompletableDeferred<ParcelFileDescriptor>,
        ) : State
        data class Connected(
            val connection: ServiceConnection,
            val channel: ParcelFileDescriptor,
        ) : State
        data class Transferred(val connection: ServiceConnection) : State
        data object Closed : State
    }
}
