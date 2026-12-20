package com.ririv.infinity.webui

import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.infinity_app_host.NativeExecutionDiscoveryResult
import uniffi.infinity_app_host.NativeExecutionProviderCandidate

class AndroidExecutionDiscoveryTest {
    @Test
    fun readsCurrentNativeCandidatesOnEveryCall() {
        var candidates = emptyList<AppExecutionProviderCandidate>()
        val discovery = AndroidExecutionDiscovery(listOf({ candidates }))
        assertEquals(NativeExecutionDiscoveryResult.Available(emptyList()), discovery.discover())

        candidates = listOf(AppExecutionProviderCandidate("local:termux", "Termux", "local:termux"))
        assertEquals(
            NativeExecutionDiscoveryResult.Available(
                listOf(NativeExecutionProviderCandidate("local:termux", "local:termux", "Termux")),
            ),
            discovery.discover(),
        )
    }

    @Test
    fun discoveryFailureIsNotAnEmptyList() {
        val discovery = AndroidExecutionDiscovery(listOf({ error("provider unavailable") }))
        assertEquals(NativeExecutionDiscoveryResult.Failed("provider unavailable"), discovery.discover())
    }
}
