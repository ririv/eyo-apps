package com.ririv.infinity.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserPageFitTest {
    @Test fun portraitWindowKeepsTheDesktopCanvasCenteredAndUsesOneScale() {
        assertEquals(BrowserPageFit(.25f, 0f, 160f), BrowserPageFit.calculate(1280, 800, 320, 520))
        assertEquals(BrowserPageFit(.5f, 0f, 320f), BrowserPageFit.calculate(1280, 800, 640, 1040))
    }

    @Test fun widerWindowFitsItsHeightWithoutStretchingThePage() {
        assertEquals(BrowserPageFit(.75f, 120f, 0f), BrowserPageFit.calculate(1280, 800, 1200, 600))
    }
}
