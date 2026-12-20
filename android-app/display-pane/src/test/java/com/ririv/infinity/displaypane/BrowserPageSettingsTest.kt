package com.ririv.infinity.displaypane

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserPageSettingsTest {
    @Test fun newPageStartsWithFixedDesktopCanvas() {
        val settings = BrowserPageSettings()
        assertEquals(BrowserSiteMode.DESKTOP, settings.siteMode)
        assertEquals(BrowserPageLayout.FIXED, settings.layout)
        assertEquals(1280, settings.canvas(desktop = 1280, mobile = 411, window = 280))
        assertEquals(1280, settings.canvas(desktop = 1280, mobile = 411, window = 360))
    }

    @Test fun followWindowUsesCurrentSizeIndependentlyOfSiteIdentity() {
        for (mode in BrowserSiteMode.entries) {
            val settings = BrowserPageSettings(mode, BrowserPageLayout.FOLLOW_WINDOW)
            assertEquals(280, settings.canvas(desktop = 1280, mobile = 411, window = 280))
            assertEquals(360, settings.canvas(desktop = 1280, mobile = 411, window = 360))
        }
    }

    @Test fun returningToFixedMobileUsesOriginalMobileCanvas() {
        val reflow = BrowserPageSettings(BrowserSiteMode.MOBILE, BrowserPageLayout.FOLLOW_WINDOW)
        val settings = reflow.copy(layout = BrowserPageLayout.FIXED)
        assertEquals(411, settings.canvas(desktop = 1280, mobile = 411, window = 280))
    }

    @Test fun windowRatioReferenceFollowsSiteModeWithoutDependingOnReflowOutput() {
        for (layout in BrowserPageLayout.entries) {
            val desktop = BrowserPageSettings(BrowserSiteMode.DESKTOP, layout)
            val mobile = BrowserPageSettings(BrowserSiteMode.MOBILE, layout)
            assertEquals(1280 to 800, desktop.windowReference(1280 to 800, 411 to 815))
            assertEquals(411 to 815, mobile.windowReference(1280 to 800, 411 to 815))
        }
    }
}
