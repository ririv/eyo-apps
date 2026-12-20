package com.ririv.infinity.localadb

import org.junit.Assert.*
import org.junit.Test

class LocalAdbServiceTest {
    @Test fun pairingAndConnectionServicesHaveDistinctPurposes() {
        assertTrue(LocalAdbService.PAIRING.accepts("_adb-tls-pairing._tcp.", "adb-device"))
        assertFalse(LocalAdbService.PAIRING.accepts("_adb-tls-connect._tcp", "adb-device"))
        assertTrue(LocalAdbService.CONNECTION.accepts("_ADB-TLS-CONNECT._TCP", "adb-device"))
        assertFalse(LocalAdbService.CONNECTION.accepts("_adb-tls-pairing._tcp", "adb-device"))
    }

    @Test fun pairingCodeFlowDoesNotSelectQrPairingService() {
        assertFalse(LocalAdbService.PAIRING.accepts("_adb-tls-pairing._tcp", "studio-qr-code"))
        assertFalse(LocalAdbService.PAIRING.accepts("_adb-tls-pairing._tcp", "unknown-service"))
    }
}
