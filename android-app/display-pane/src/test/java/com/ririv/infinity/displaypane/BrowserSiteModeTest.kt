package com.ririv.infinity.displaypane

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserSiteModeTest {
    @Test fun desktopRequestPreservesTheInstalledChromiumVersion() {
        val engine = "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/157.0.8103.50"
        assertEquals("Mozilla/5.0 (X11; Linux x86_64) $engine Safari/537.36", desktopBrowserUserAgent(
            "Mozilla/5.0 (Linux; Android 16; RMX50) $engine Mobile Safari/537.36",
        ))
    }
}
