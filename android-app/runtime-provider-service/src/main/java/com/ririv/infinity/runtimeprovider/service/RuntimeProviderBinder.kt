package com.ririv.infinity.runtimeprovider.service

import android.os.Binder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.androidipc.IRuntimeProvider

data class RuntimeProviderCaller(
    val uid: Int,
)

sealed interface RuntimeProviderAuthorization {
    data object Allowed : RuntimeProviderAuthorization
    data class Denied(val message: String) : RuntimeProviderAuthorization
}

fun interface RuntimeProviderAuthorizer {
    fun authorize(caller: RuntimeProviderCaller): RuntimeProviderAuthorization
}

fun interface RuntimeProviderStreamAcceptor {
    /** Takes ownership of the provider endpoint and connects it to the Rust exec-server. */
    fun accept(
        caller: RuntimeProviderCaller,
        providerEndpoint: ParcelFileDescriptor,
    )
}

/** Authorizes clients and opens an opaque byte stream to a provider-owned Rust exec-server. */
class RuntimeProviderBinder(
    private val authorizer: RuntimeProviderAuthorizer,
    private val streamAcceptor: RuntimeProviderStreamAcceptor,
) : IRuntimeProvider.Stub() {
    override fun openChannel(): ParcelFileDescriptor {
        val caller = RuntimeProviderCaller(Binder.getCallingUid())
        when (val authorization = authorizer.authorize(caller)) {
            RuntimeProviderAuthorization.Allowed -> Unit
            is RuntimeProviderAuthorization.Denied -> throw SecurityException(authorization.message)
        }

        // exec-server 使用换行分隔的连续 JSON-RPC 字节流；这里必须保持 SOCK_STREAM 语义，
        // 不能使用会保留消息边界的 SOCK_SEQPACKET。
        val endpoints = ParcelFileDescriptor.createSocketPair()
        val providerEndpoint = endpoints[0]
        val clientEndpoint = endpoints[1]
        try {
            streamAcceptor.accept(caller, providerEndpoint)
        } catch (error: Exception) {
            providerEndpoint.close()
            clientEndpoint.close()
            throw error
        }
        return clientEndpoint
    }
}
