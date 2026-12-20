package com.ririv.infinity.viewportchrome

import org.junit.Assert.*
import org.junit.Test

class ViewportChromeCoordinatorTest {
    private val first = ViewportChromeScope("first")
    private val second = ViewportChromeScope("second")

    @Test fun `原生编辑及其键盘关闭过程不改变网页视口策略`() {
        for (editor in listOf(ViewportEditor.ADDRESS, ViewportEditor.MESSAGE)) {
            val chrome = ViewportChromeCoordinator()
            chrome.activate(first)
            chrome.focus(first, editor, true)
            for (bottom in listOf(0, 20, 100, 300)) {
                chrome.onIme(bottom)
                assertFalse(chrome.state.value.editing(ViewportEditor.CONTENT))
            }
            chrome.focus(first, editor, false)
            for (bottom in listOf(300, 150, 20, 0)) {
                chrome.onIme(bottom)
                assertFalse(chrome.state.value.editing(ViewportEditor.CONTENT))
            }
        }
    }

    @Test fun `只有网页编辑器可以启用内容键盘避让且可再次聚焦`() {
        val chrome = ViewportChromeCoordinator()
        chrome.activate(first)
        assertFalse(chrome.state.value.editing(ViewportEditor.CONTENT))
        repeat(2) {
            chrome.focus(first, ViewportEditor.CONTENT, true)
            chrome.onIme(300)
            assertTrue(chrome.state.value.editing(ViewportEditor.CONTENT))
            assertTrue(chrome.state.value.browserBarVisible)
            chrome.onIme(0)
            assertFalse(chrome.state.value.editing(ViewportEditor.CONTENT))
        }
    }

    @Test fun `网页转地址编辑后迟到的网页失焦不能改写编辑权`() {
        val chrome = ViewportChromeCoordinator()
        chrome.activate(first)
        chrome.focus(first, ViewportEditor.CONTENT, true)
        chrome.onIme(300)
        chrome.focus(first, ViewportEditor.ADDRESS, true)
        chrome.focus(first, ViewportEditor.CONTENT, false)
        assertTrue(chrome.state.value.editing(ViewportEditor.ADDRESS))
        assertFalse(chrome.state.value.editing(ViewportEditor.CONTENT))
    }

    @Test fun `浏览时显示栏而聊天编辑时隐藏栏`() {
        val chrome = ViewportChromeCoordinator()
        assertFalse(chrome.state.value.browserBarVisible)
        chrome.activate(first)
        assertTrue(chrome.state.value.browserBarVisible)
        chrome.focus(first, ViewportEditor.MESSAGE, true)
        assertFalse(chrome.state.value.browserBarVisible)
        chrome.focus(first, ViewportEditor.MESSAGE, false)
        assertTrue(chrome.state.value.browserBarVisible)
    }

    @Test fun `地址编辑不隐藏浏览器栏且只临时压缩聊天`() {
        val chrome = ViewportChromeCoordinator()
        chrome.activate(first)
        chrome.focus(first, ViewportEditor.ADDRESS, true)
        assertTrue(chrome.state.value.editing(ViewportEditor.ADDRESS))
        assertTrue(chrome.state.value.browserBarVisible)
        chrome.onIme(0)
        assertTrue(chrome.state.value.editing(ViewportEditor.ADDRESS))
        chrome.onIme(300)
        chrome.onIme(0)
        assertFalse(chrome.state.value.editing(ViewportEditor.ADDRESS))
    }

    @Test fun `焦点交接忽略旧编辑器迟到的失焦`() {
        val chrome = ViewportChromeCoordinator()
        chrome.activate(first)
        chrome.focus(first, ViewportEditor.ADDRESS, true)
        chrome.focus(first, ViewportEditor.MESSAGE, true)
        chrome.focus(first, ViewportEditor.ADDRESS, false)
        assertTrue(chrome.state.value.editing(ViewportEditor.MESSAGE))
        chrome.onIme(280)
        chrome.onIme(0)
        assertTrue(chrome.state.value.browserBarVisible)
    }

    @Test fun `重复激活保留编辑切会话清理编辑且忽略旧宿主回调`() {
        val chrome = ViewportChromeCoordinator()
        chrome.activate(first)
        chrome.focus(first, ViewportEditor.MESSAGE, true)
        chrome.activate(first)
        assertTrue(chrome.state.value.editing(ViewportEditor.MESSAGE))
        chrome.activate(second)
        chrome.deactivate(first)
        chrome.focus(first, ViewportEditor.MESSAGE, true)
        assertEquals(ViewportChromeState.Browser(second, ViewportInteraction.Browsing), chrome.state.value)
        chrome.deactivate(second)
        assertEquals(ViewportChromeState.Inactive, chrome.state.value)
    }
}
