package com.ririv.infinity.displaypane

import android.util.Size
import kotlin.math.roundToInt

enum class BrowserPageLayout { FIXED, FOLLOW_WINDOW }

fun desktopBrowserCanvas(density: Float): Size = Size((1280 * density).roundToInt(), (800 * density).roundToInt())

/** Website identity and layout are independent choices for one retained page. */
data class BrowserPageSettings(
    val siteMode: BrowserSiteMode = BrowserSiteMode.DESKTOP,
    val layout: BrowserPageLayout = BrowserPageLayout.FIXED,
) {
    internal fun <T> canvas(desktop: T, mobile: T, window: T): T = when (layout) {
        BrowserPageLayout.FOLLOW_WINDOW -> window
        BrowserPageLayout.FIXED -> windowReference(desktop, mobile)
    }

    // 外框比例来自网站版本，随窗口排版不能再用自己的输出尺寸反过来决定外框。
    internal fun <T> windowReference(desktop: T, mobile: T): T = when (siteMode) {
        BrowserSiteMode.DESKTOP -> desktop
        BrowserSiteMode.MOBILE -> mobile
    }
}
