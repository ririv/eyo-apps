package com.ririv.infinity.termux

import android.content.Intent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxIntegrationTest {
    private class Setup : TermuxSetupAccess {
        var installed = true
        var verified = true
        var attempts = 0
        override fun isInstalled() = installed
        override fun launchIntent(): Intent? = error("此测试不打开页面")
        override suspend fun verify(): Boolean {
            attempts++
            return verified
        }
    }

    private class Host : TermuxIntegrationHost {
        var permission: TermuxCommandPermission = TermuxCommandPermission.Granted
        var requests = 0
        var permissionAfterRequest: TermuxCommandPermission = TermuxCommandPermission.Granted
        override fun commandPermission() = permission
        override suspend fun requestCommandPermission() {
            requests++
            permission = permissionAfterRequest
        }
        override suspend fun openActivity(intent: Intent): Boolean = error("此测试不打开页面")
    }

    @Test
    fun `新会话只在安装后首次申请且不执行额外检测命令`() = runBlocking {
        val setup = Setup().apply { installed = false }
        val host = Host().apply { permission = TermuxCommandPermission.Missing.FIRST_DIALOG }
        val integration = TermuxIntegration(setup, host)
        assertEquals(TermuxIntegrationStatus.NotInstalled, integration.prepareSession())
        setup.installed = true
        integration.status()
        assertEquals(0, host.requests)
        repeat(2) {
            assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.UNVERIFIED), integration.prepareSession())
        }
        assertEquals(1, host.requests)
        assertEquals(0, setup.attempts)
    }

    @Test
    fun `拒绝后重建会话不再弹窗也不跳设置但允许手动授权`() = runBlocking {
        val setup = Setup()
        val host = Host().apply {
            permission = TermuxCommandPermission.Missing.FIRST_DIALOG
            permissionAfterRequest = TermuxCommandPermission.Missing.DIALOG
        }
        val denied = TermuxIntegrationStatus.AwaitingPermission(TermuxCommandPermission.Missing.DIALOG)
        repeat(2) { assertEquals(denied, TermuxIntegration(setup, host).prepareSession()) }
        host.permission = TermuxCommandPermission.Missing.SETTINGS
        val integration = TermuxIntegration(setup, host)
        assertEquals(TermuxIntegrationStatus.AwaitingPermission(TermuxCommandPermission.Missing.SETTINGS), integration.prepareSession())
        assertEquals(1, host.requests)
        host.permissionAfterRequest = TermuxCommandPermission.Granted
        assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.UNVERIFIED), integration.grant())
        assertEquals(2, host.requests)
    }

    @Test
    fun `未安装或未授权时不会发起连通测试`() = runBlocking {
        val setup = Setup().apply { installed = false }
        val host = Host().apply { permission = TermuxCommandPermission.Missing.DIALOG }
        val integration = TermuxIntegration(setup, host)
        assertEquals(TermuxIntegrationStatus.NotInstalled, integration.status())
        assertTrue(runCatching { integration.verify() }.isFailure)
        setup.installed = true
        assertEquals(
            TermuxIntegrationStatus.AwaitingPermission(TermuxCommandPermission.Missing.DIALOG),
            integration.status(),
        )
        assertTrue(runCatching { integration.verify() }.isFailure)
        assertEquals(0, setup.attempts)
        assertEquals(0, host.requests)
        assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.UNVERIFIED), integration.grant())
        assertEquals(1, host.requests)
    }

    @Test
    fun `连通测试结果归提供方保存且撤销授权后失效`() = runBlocking {
        val setup = Setup().apply { verified = false }
        val host = Host()
        val integration = TermuxIntegration(setup, host)
        assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.BLOCKED), integration.verify())
        assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.BLOCKED), integration.status())
        assertEquals(1, setup.attempts)

        setup.verified = true
        assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.ALLOWED), integration.verify())
        host.permission = TermuxCommandPermission.Missing.SETTINGS
        assertEquals(
            TermuxIntegrationStatus.AwaitingPermission(TermuxCommandPermission.Missing.SETTINGS),
            integration.status(),
        )
        host.permission = TermuxCommandPermission.Granted
        assertEquals(TermuxIntegrationStatus.Authorized(TermuxExternalApps.UNVERIFIED), integration.status())
        assertEquals(2, setup.attempts)
    }
}
