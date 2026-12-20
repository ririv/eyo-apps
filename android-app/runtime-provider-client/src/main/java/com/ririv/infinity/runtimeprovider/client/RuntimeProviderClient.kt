package com.ririv.infinity.runtimeprovider.client

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDescription
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderWireCodec

data class RuntimeProviderDescriptor(
    val id: String,
    val displayName: String,
    val environmentId: String,
    val hasControlProtocol: Boolean,
)

fun interface RuntimeProviderStreamAttacher {
    /** Takes ownership of [rawFileDescriptor], including when attachment fails. */
    suspend fun attach(environmentId: String, rawFileDescriptor: Int)
}

/** Discovers Android transports and attaches an explicitly selected provider to Rust. */
class RuntimeProviderClient(
    context: Context,
    private val streamAttacher: RuntimeProviderStreamAttacher,
    private val waylandChannelSource: RuntimeProviderWaylandChannelSource,
) : AutoCloseable {
    private val discovery = RuntimeProviderDiscovery(context)
    private val applicationContext = context.applicationContext
    private val connectMutex = Mutex()
    private val connectionsLock = Any()
    private val connections = mutableMapOf<String, RuntimeProviderAttachment>()

    fun discover(): List<RuntimeProviderDescriptor> =
        discovery.descriptors()

    suspend fun connect(providerId: String): RuntimeProviderDescriptor = connectMutex.withLock {
        // 显式 connect 表示创建新通道。Binder 仍存活不代表已移交给 Rust 的
        // exec-server 字节流仍然可用；不能在故障恢复时直接返回旧附件。
        synchronized(connectionsLock) {
            connections.remove(providerId)
        }?.close()

        val candidate = requireCandidate(providerId)
        val descriptor = candidate.toDescriptor()
        var disconnectReason: String? = null
        lateinit var attachment: RuntimeProviderAttachment
        lateinit var executionConnection: RuntimeProviderConnection
        executionConnection = RuntimeProviderConnection(
            context = applicationContext,
            candidate = candidate,
            observer = object : RuntimeProviderConnectionObserver {
                override fun onDisconnected(reason: String) {
                    val removed = synchronized(connectionsLock) {
                        disconnectReason = reason
                        connections[providerId]
                            ?.takeIf { current -> current.execution === executionConnection }
                            ?.also { connections.remove(providerId) }
                    }
                    removed?.closeWayland()
                }
            },
        )
        val waylandConnection = when (val capability = candidate.wayland) {
            RuntimeProviderWaylandCapability.Unsupported ->
                RuntimeProviderWaylandAttachment.Unsupported
            is RuntimeProviderWaylandCapability.Available ->
                RuntimeProviderWaylandAttachment.Connected(
                    RuntimeProviderWaylandConnection(
                        context = applicationContext,
                        component = capability.component,
                        channelSource = waylandChannelSource,
                        observer = RuntimeProviderWaylandConnectionObserver { reason ->
                            val removed = synchronized(connectionsLock) {
                                disconnectReason = reason
                                connections[providerId]
                                    ?.takeIf { current -> current === attachment }
                                    ?.also { connections.remove(providerId) }
                            }
                            removed?.closeExecution()
                        },
                    ),
                )
        }
        attachment = RuntimeProviderAttachment(executionConnection, waylandConnection)
        try {
            connectWayland(waylandConnection)
            executionConnection.connect()
            val rawFileDescriptor = executionConnection.takeChannel().detachFd()
            streamAttacher.attach(descriptor.environmentId, rawFileDescriptor)
        } catch (error: Throwable) {
            attachment.close()
            throw error
        }
        val registration = synchronized(connectionsLock) {
            disconnectReason?.let(ConnectionRegistration::Disconnected)
                ?: ConnectionRegistration.Attached(connections.put(providerId, attachment))
        }
        when (registration) {
            is ConnectionRegistration.Attached -> registration.previous?.close()
            is ConnectionRegistration.Disconnected -> {
                attachment.close()
                throw IllegalStateException(registration.reason)
            }
        }
        descriptor
    }

    suspend fun connectControl(providerId: String): RuntimeProviderConnectedControl {
        val candidate = requireCandidate(providerId)
        val component = when (val capability = candidate.control) {
            RuntimeProviderControlCapability.Unsupported ->
                throw IllegalStateException("Runtime Provider 不支持独立控制协议：$providerId")
            is RuntimeProviderControlCapability.Available -> capability.component
        }
        val session = RuntimeProviderControlConnection(applicationContext, component).openSession()
        val description = try {
            when (val result = session.request(RuntimeProviderRequest.Describe)) {
                is RuntimeProviderCallResult.Success ->
                    RuntimeProviderWireCodec.decodeDescription(result.resultJson)
                is RuntimeProviderCallResult.Failure -> throw RuntimeProviderControlException(
                    result.code,
                    result.message,
                )
            }
        } catch (error: Throwable) {
            session.close()
            throw error
        }
        require(description.protocolVersion == 1) {
            "Runtime Provider 协议版本不兼容：${description.protocolVersion}"
        }
        return RuntimeProviderConnectedControl(description, session)
    }

    override fun close() {
        val active = synchronized(connectionsLock) {
            connections.values.toList().also { connections.clear() }
        }
        active.forEach(RuntimeProviderAttachment::close)
    }

    private fun requireCandidate(providerId: String): RuntimeProviderCandidate =
        discovery.discover().firstOrNull { candidate -> candidate.id == providerId }
            ?: throw IllegalArgumentException("Runtime Provider 不存在或已不可用：$providerId")

    private suspend fun connectWayland(attachment: RuntimeProviderWaylandAttachment) {
        when (attachment) {
            RuntimeProviderWaylandAttachment.Unsupported -> Unit
            is RuntimeProviderWaylandAttachment.Connected -> attachment.connection.connect()
        }
    }

    private sealed interface ConnectionRegistration {
        data class Attached(
            val previous: RuntimeProviderAttachment?,
        ) : ConnectionRegistration

        data class Disconnected(
            val reason: String,
        ) : ConnectionRegistration
    }

    private data class RuntimeProviderAttachment(
        val execution: RuntimeProviderConnection,
        val wayland: RuntimeProviderWaylandAttachment,
    ) : AutoCloseable {
        override fun close() {
            try {
                execution.close()
            } finally {
                closeWayland()
            }
        }

        fun closeWayland() {
            wayland.close()
        }

        fun closeExecution() {
            execution.close()
        }
    }

    private sealed interface RuntimeProviderWaylandAttachment : AutoCloseable {
        data object Unsupported : RuntimeProviderWaylandAttachment {
            override fun close() = Unit
        }

        data class Connected(
            val connection: RuntimeProviderWaylandConnection,
        ) : RuntimeProviderWaylandAttachment {
            override fun close() = connection.close()
        }
    }
}

data class RuntimeProviderConnectedControl(
    val description: RuntimeProviderDescription,
    val session: RuntimeProviderControlSession,
) : AutoCloseable {
    override fun close() = session.close()
}

class RuntimeProviderControlException(
    val code: Int,
    message: String,
) : IllegalStateException(message)
