package com.ririv.infinity.webui

import com.ririv.infinity.termux.TermuxCommandPermission
import com.ririv.infinity.termux.TermuxExternalApps
import com.ririv.infinity.termux.TermuxIntegrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxIntegrationRpcTest {
    @Test
    fun `未安装和待授权仍按已有网页协议编码`() {
        val notInstalled = TermuxIntegrationStatus.NotInstalled.toTermuxJson()
        assertFalse(notInstalled.getBoolean("installed"))
        assertFalse(notInstalled.has("externalApps"))

        val awaiting = TermuxIntegrationStatus.AwaitingPermission(TermuxCommandPermission.Missing.SETTINGS)
            .toTermuxJson()
        assertTrue(awaiting.getBoolean("installed"))
        val permission = awaiting.getJSONObject("permission")
        assertEquals("missing", permission.getString("state"))
        assertEquals("settings", permission.getString("grant"))
        assertEquals("unverified", awaiting.getJSONObject("externalApps").getString("state"))
    }

    @Test
    fun `已授权不等于连通成功`() {
        val blocked = TermuxIntegrationStatus.Authorized(TermuxExternalApps.BLOCKED).toTermuxJson()
        assertEquals("granted", blocked.getJSONObject("permission").getString("state"))
        assertEquals("blocked", blocked.getJSONObject("externalApps").getString("state"))
    }
}
