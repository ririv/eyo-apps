package com.ririv.infinity.webui

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositeExecutionProviderAccessTest {
    @Test
    fun noInstalledProviderIsAnEmptyDiscovery() {
        val access = CompositeExecutionProviderAccess(listOf(FakeProvider(), FakeProvider()))
        assertTrue(access.discover().isEmpty())
    }

    @Test
    fun connectsOnlyTheExplicitlySelectedProvider() = runTest {
        val termux = FakeProvider(AppExecutionProviderCandidate("termux", "Termux", "local:termux"))
        val external = FakeProvider(AppExecutionProviderCandidate("external", "Runtime", "local:runtime:external"))
        val access = CompositeExecutionProviderAccess(listOf(termux, external))
        assertEquals(listOf("termux", "external"), access.discover().map { it.id })
        assertEquals("local:runtime:external", access.connect("external", ProviderConnection.ON_DEMAND).environmentId)
        assertTrue(termux.connected.isEmpty())
        assertEquals(listOf("external"), external.connected)
    }

    @Test
    fun termuxOnlyRequestsPermissionOnDemand() = runTest {
        val requests = mutableListOf<String>()
        val request: suspend (String) -> Boolean = { requests.add(it) }
        assertFalse(termuxPermissionGranted(ProviderConnection.STARTUP, false, request))
        assertTrue(termuxPermissionGranted(ProviderConnection.STARTUP, true, request))
        assertTrue(termuxPermissionGranted(ProviderConnection.ON_DEMAND, true, request))
        assertTrue(requests.isEmpty())
        assertTrue(termuxPermissionGranted(ProviderConnection.ON_DEMAND, false, request))
        assertEquals(listOf("com.termux.permission.RUN_COMMAND"), requests)
        assertFalse(termuxPermissionGranted(ProviderConnection.ON_DEMAND, false) { false })
    }

    private class FakeProvider(private val candidate: AppExecutionProviderCandidate? = null) :
        AppExecutionProviderAccess {
        val connected = mutableListOf<String>()
        override fun discover() = listOfNotNull(candidate)
        override suspend fun connect(providerId: String, trigger: ProviderConnection): AppExecutionProviderCandidate {
            connected += providerId
            return requireNotNull(candidate).also { require(it.id == providerId) }
        }
        override fun close() = Unit
    }
}
