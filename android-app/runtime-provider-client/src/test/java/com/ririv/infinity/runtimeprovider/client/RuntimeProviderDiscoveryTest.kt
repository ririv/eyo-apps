package com.ririv.infinity.runtimeprovider.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeProviderDiscoveryTest {
    @Test
    fun bothDistributionsDiscoverTheIndependentProviderWithoutListingTheirOwnService() {
        val provider = "com.ririv.infinity.runtimeprovider"
        for (host in listOf("com.ririv.eyo", "com.ririv.eyo.play", "com.ririv.eyo.debug")) {
            assertTrue(isExternalProviderService(host, provider, exported = true))
            assertFalse(isExternalProviderService(host, provider, exported = false))
            assertFalse(isExternalProviderService(host, host, exported = true))
        }
    }
}
