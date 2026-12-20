package com.ririv.infinity.webviewhost

import org.junit.Assert.assertEquals
import org.junit.Test

class WebUiDocumentTest {
    private val entry = "https://appassets.androidplatform.net/assets/index.html"

    @Test
    fun `重建保留内部路由但拒绝外站文档`() {
        val active = WebUiDocument.Active(entry).navigated(entry, "$entry#/settings/appearance")
        assertEquals("$entry#/settings/appearance", active.pageUrl)
        assertEquals(active, active.navigated(entry, "https://example.com/"))
    }

    @Test
    fun `渲染器退出保留路由直到显式恢复且不受迟到导航影响`() {
        for (reason in RendererExit.entries) {
            val active = WebUiDocument.Active("$entry#/chat")
            val unavailable = active.rendererExited(reason) as WebUiDocument.Unavailable
            assertEquals(reason, unavailable.reason)
            assertEquals(unavailable, unavailable.navigated(entry, "$entry#/settings"))
            assertEquals(active, unavailable.recover())
        }
    }

    @Test
    fun `进程重建还原内部路由与退出原因而不是自动加载基础页`() {
        val active = WebUiDocument.Active("$entry#/settings/appearance")
        assertEquals(active, restoreWebUiDocument(entry, active.save()))
        for (reason in RendererExit.entries) {
            val unavailable = active.rendererExited(reason)
            assertEquals(unavailable, restoreWebUiDocument(entry, unavailable.save()))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `保存状态的外站地址不能作为有权限的应用入口恢复`() {
        restoreWebUiDocument(entry, listOf("active", "https://example.com/#/chat"))
    }
}
