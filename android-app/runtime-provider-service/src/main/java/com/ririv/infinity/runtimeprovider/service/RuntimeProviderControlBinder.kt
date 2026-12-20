package com.ririv.infinity.runtimeprovider.service

import android.os.Binder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.androidipc.IRuntimeProviderControl

fun interface RuntimeProviderControlChannelAcceptor {
    /** 接管 Provider 侧端点并维持独立控制会话。 */
    fun accept(
        caller: RuntimeProviderCaller,
        providerEndpoint: ParcelFileDescriptor,
    )
}

/** 为持久控制协议打开独立双工流，不与 Codex exec-server 通道复用。 */
class RuntimeProviderControlBinder(
    private val authorizer: RuntimeProviderAuthorizer,
    private val acceptor: RuntimeProviderControlChannelAcceptor,
) : IRuntimeProviderControl.Stub() {
    override fun openControlChannel(): ParcelFileDescriptor {
        val caller = RuntimeProviderCaller(Binder.getCallingUid())
        when (val authorization = authorizer.authorize(caller)) {
            RuntimeProviderAuthorization.Allowed -> Unit
            is RuntimeProviderAuthorization.Denied -> throw SecurityException(authorization.message)
        }
        val endpoints = ParcelFileDescriptor.createSocketPair()
        val providerEndpoint = endpoints[0]
        val clientEndpoint = endpoints[1]
        try {
            acceptor.accept(caller, providerEndpoint)
        } catch (error: Throwable) {
            providerEndpoint.close()
            clientEndpoint.close()
            throw error
        }
        return clientEndpoint
    }
}
