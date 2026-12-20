package com.ririv.infinity.webviewhost

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebUiNavigationTest {
    @Test
    fun `SPA fragment 变化仍然指向同一个文档`() {
        assertTrue(
            pointsToSameDocument(
                "https://appassets.androidplatform.net/assets/index.html#/chat",
                "https://appassets.androidplatform.net/assets/index.html",
            ),
        )
    }

    @Test
    fun `文档路径或查询参数变化时重新加载`() {
        assertFalse(
            pointsToSameDocument(
                "https://appassets.androidplatform.net/assets/other.html",
                "https://appassets.androidplatform.net/assets/index.html",
            ),
        )
        assertFalse(
            pointsToSameDocument(
                "https://example.com/index.html?mode=one",
                "https://example.com/index.html?mode=two",
            ),
        )
    }
}
