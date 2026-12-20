package com.ririv.infinity.phonecontrol

import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenClearanceTest {
    private val screen = PrimaryScreenGeometry(1001, 2001, 0)

    @Test
    fun `控件树和截图都不依赖浮窗位置 但只有截图整屏避让`() {
        val tree = PreparedScreenOperation(ScreenClearance.None) { Unit }
        val screenshot = PreparedScreenOperation(ScreenClearance.FullDisplay) { Unit }
        assertFalse(tree.requiresClearance { error("读取控件树不应测量浮窗") })
        assertTrue(screenshot.requiresClearance { error("截图不应测量浮窗") })
    }

    @Test
    fun `手势仍按浮窗的遮挡结果避让`() {
        val tap = AndroidDisplayInput.Tap(AndroidDisplayPoint(.5f, .5f))
        val operation = PreparedScreenOperation(tap.screenClearance(screen)) { Unit }
        assertTrue(operation.requiresClearance { true })
        assertFalse(operation.requiresClearance { false })
    }

    @Test
    fun `点击按主屏像素命中卡片而不是将整个屏幕视为遮挡`() {
        val point = AndroidDisplayPoint(.125f, .5f)
        val tap = ScreenGesturePath.inDisplay(point, point, screen)
        assertTrue(tap.intersects(120, 990, 140, 1020))
        assertFalse(tap.intersects(105, 990, 125, 1020))
        assertFalse(tap.intersects(140, 990, 160, 1020))
    }

    @Test
    fun `滑动两端都在卡片外但中段穿过时需要避让`() {
        val swipe = ScreenGesturePath.inDisplay(
            AndroidDisplayPoint(.125f, .5f), AndroidDisplayPoint(.75f, .5f), screen,
        )
        assertTrue(swipe.intersects(400, 950, 500, 1050))
        assertFalse(swipe.intersects(400, 1050, 500, 1100))
    }

    @Test
    fun `滑动的包围矩形重叠但路径未碰到卡片时保持显示`() {
        val swipe = ScreenGesturePath.inDisplay(
            AndroidDisplayPoint(.125f, .125f), AndroidDisplayPoint(.875f, .875f), screen,
        )
        assertFalse(swipe.intersects(160, 1420, 240, 1480))
        assertTrue(swipe.intersects(420, 920, 560, 1080))
    }

    @Test
    fun `长按是原地手势且按键延续整屏避让`() {
        val point = AndroidDisplayPoint(.625f, .5f)
        val stationary = AndroidDisplayInput.Swipe(point, point, durationMs = 700).screenClearance(screen)
        assertTrue((stationary as ScreenClearance.Gesture).path.intersects(600, 950, 640, 1050))
        assertEquals(ScreenClearance.FullDisplay, AndroidDisplayInput.Key(4).screenClearance(screen))
    }
}
