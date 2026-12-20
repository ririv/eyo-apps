package com.ririv.infinity.runtimeprovider.service

import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.androidipc.IRuntimeWaylandProvider
import com.ririv.infinity.runtimeprovider.androidipc.IWaylandClientChannelSource

/** Stores one caller-owned Wayland channel source per authorized Android UID. */
class RuntimeProviderWaylandClientRegistry : AutoCloseable {
    private val lock = Any()
    private val sources = mutableMapOf<Int, RegisteredSource>()

    fun attach(caller: RuntimeProviderCaller, source: IWaylandClientChannelSource) {
        val binder = source.asBinder()
        val deathRecipient = IBinder.DeathRecipient { removeIfCurrent(caller.uid, binder) }
        binder.linkToDeath(deathRecipient, 0)
        val previous = synchronized(lock) {
            sources.put(caller.uid, RegisteredSource(source, binder, deathRecipient))
        }
        previous?.unlinkDeathRecipient()
    }

    fun detach(caller: RuntimeProviderCaller, source: IWaylandClientChannelSource) {
        val binder = source.asBinder()
        val removed = synchronized(lock) {
            sources[caller.uid]
                ?.takeIf { registered -> registered.binder === binder }
                ?.also { sources.remove(caller.uid) }
        }
        removed?.unlinkDeathRecipient()
    }

    fun openClientChannel(
        caller: RuntimeProviderCaller,
        threadId: String,
    ): ParcelFileDescriptor {
        require(threadId.isNotBlank()) { "threadId 不能为空" }
        val source = synchronized(lock) { sources[caller.uid]?.source }
            ?: throw IllegalStateException("调用方尚未注册 Wayland 通道源：uid=${caller.uid}")
        return requireNotNull(source.openClientChannel(threadId)) {
            "调用方为 Wayland 会话返回了空通道：$threadId"
        }
    }

    override fun close() {
        val removed = synchronized(lock) {
            sources.values.toList().also { sources.clear() }
        }
        removed.forEach(RegisteredSource::unlinkDeathRecipient)
    }

    private fun removeIfCurrent(uid: Int, binder: IBinder) {
        synchronized(lock) {
            if (sources[uid]?.binder === binder) sources.remove(uid)
        }
    }

    private data class RegisteredSource(
        val source: IWaylandClientChannelSource,
        val binder: IBinder,
        val deathRecipient: IBinder.DeathRecipient,
    ) {
        fun unlinkDeathRecipient() {
            binder.unlinkToDeath(deathRecipient, 0)
        }
    }
}

/** Authorizes and registers the host compositor source independently from exec-server transport. */
class RuntimeProviderWaylandBinder(
    private val authorizer: RuntimeProviderAuthorizer,
    private val registry: RuntimeProviderWaylandClientRegistry,
) : IRuntimeWaylandProvider.Stub() {
    override fun attachClientChannelSource(source: IWaylandClientChannelSource) {
        val caller = authorizedCaller()
        registry.attach(caller, source)
    }

    override fun detachClientChannelSource(source: IWaylandClientChannelSource) {
        val caller = authorizedCaller()
        registry.detach(caller, source)
    }

    private fun authorizedCaller(): RuntimeProviderCaller {
        val caller = RuntimeProviderCaller(Binder.getCallingUid())
        when (val authorization = authorizer.authorize(caller)) {
            RuntimeProviderAuthorization.Allowed -> Unit
            is RuntimeProviderAuthorization.Denied -> throw SecurityException(authorization.message)
        }
        return caller
    }
}
