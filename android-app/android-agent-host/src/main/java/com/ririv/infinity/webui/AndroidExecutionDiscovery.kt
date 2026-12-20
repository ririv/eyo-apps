package com.ririv.infinity.webui

import android.content.Context
import uniffi.infinity_app_host.NativeExecutionDiscoveryCallback
import uniffi.infinity_app_host.NativeExecutionDiscoveryResult
import uniffi.infinity_app_host.NativeExecutionProviderCandidate

/** Called through UniFFI; none of the discovery sources owns an Activity, engine or WebView. */
internal class AndroidExecutionDiscovery(
    private val sources: List<() -> List<AppExecutionProviderCandidate>>,
) : NativeExecutionDiscoveryCallback {
    override fun discover(): NativeExecutionDiscoveryResult = try {
        NativeExecutionDiscoveryResult.Available(
            sources.flatMap { source -> source() }.map { provider ->
                NativeExecutionProviderCandidate(
                    id = provider.id,
                    environmentId = provider.environmentId,
                    displayName = provider.displayName,
                )
            },
        )
    } catch (error: Exception) {
        NativeExecutionDiscoveryResult.Failed(error.message ?: error.javaClass.simpleName)
    }
}

internal fun discoverTermuxFrom(context: Context): () -> List<AppExecutionProviderCandidate> {
    val applicationContext = context.applicationContext
    return { TermuxExecutionProviderAccess.discoverTermux(applicationContext) }
}
