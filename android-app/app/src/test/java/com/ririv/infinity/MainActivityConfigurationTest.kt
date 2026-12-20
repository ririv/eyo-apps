package com.ririv.infinity

import android.content.pm.ActivityInfo
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class MainActivityConfigurationTest {
    @Test
    fun `仅主屏全屏的小尺寸窗口锁定竖屏`() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            mainWindowRequestedOrientation(MainWindowMode.PRIMARY_FULLSCREEN, 599))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            mainWindowRequestedOrientation(MainWindowMode.PRIMARY_FULLSCREEN, 600))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            mainWindowRequestedOrientation(MainWindowMode.SYSTEM_MANAGED, 360))
    }

    @Test
    fun `主窗口声明原地处理系统主题变化`() {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val document = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = document.getElementsByTagName("activity")
        val android = "http://schemas.android.com/apk/res/android"
        val main = (0 until activities.length)
            .map { activities.item(it) as Element }
            .single { it.getAttributeNS(android, "name") == ".MainActivity" }

        // 这是宿主声明契约；实际 WebView／Activity 是否保持同一实例仍需设备验证。
        val handledChanges = main.getAttributeNS(android, "configChanges").split('|').toSet()
        assertTrue("系统主题切换不能重建主 Activity", "uiMode" in handledChanges)
        val responsiveChanges = setOf(
            "screenLayout", "density", "fontScale", "fontWeightAdjustment",
            "locale", "layoutDirection", "keyboard", "keyboardHidden", "navigation",
        )
        assertTrue("常见配置应原地分发：${responsiveChanges - handledChanges}", handledChanges.containsAll(responsiveChanges))
    }
}
