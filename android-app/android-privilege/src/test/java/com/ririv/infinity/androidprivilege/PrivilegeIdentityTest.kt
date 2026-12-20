package com.ririv.infinity.androidprivilege

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PrivilegeIdentityTest {
    @Test fun mapsActualServiceIdentityWithoutAssumingProductName() {
        assertEquals(PrivilegeIdentity.SHELL, PrivilegeIdentity.fromUid(2000))
        assertEquals(PrivilegeIdentity.ROOT, PrivilegeIdentity.fromUid(0))
        assertThrows(IllegalStateException::class.java) { PrivilegeIdentity.fromUid(10001) }
    }
}
