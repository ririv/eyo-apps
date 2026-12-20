package com.ririv.infinity.agentviewport

import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.guibridge.WaylandAgentInput
import com.ririv.infinity.virtualdisplay.AndroidDisplayControl
import com.ririv.infinity.virtualdisplay.AndroidDisplayGeometry
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

class AgentViewportBackgroundTest {
    private val thread = AgentViewportThreadId("thread")
    private val viewport = AgentViewportViewModel()

    @Test
    fun failedStartupRemovesOnlyTheMatchingBrowserWithoutChangingTheMinimizedLayout() {
        val existing = BrowserSessionId("existing")
        viewport.openAndroidDisplay(thread)
        assertTrue(viewport.setLayout(thread, AgentViewportLayout.MINIMIZED))
        viewport.openBrowserSession(thread, existing)
        viewport.removeFailedBrowserSession(thread, BrowserSessionId("stale"))
        assertEquals(existing, (viewport.state.value.visibleViewport?.pane as AgentViewportPane.Browser).sessionId)
        viewport.removeFailedBrowserSession(thread, existing)
        assertEquals(AgentViewportPaneKind.ANDROID, viewport.state.value.visibleViewport?.pane?.kind)
        assertEquals(AgentViewportLayout.MINIMIZED, viewport.state.value.visibleViewport?.layout)
    }

    @Test
    fun backgroundBrowserUpdatesAndCommandsTargetItsOriginalSession() {
        viewport.openBrowser(thread, BrowserSessionId("browser"), "https://example.test/start")
        val original = viewport.state.value.workspaces.getValue(thread).pane
        val calls = mutableListOf<WebViewPaneCommand>()
        viewport.bindBrowserControl(thread, original) { calls.add(it) }.use {
            viewport.openAndroidDisplay(thread)
            val next = AgentBrowserState("https://example.test/next", true, false, AgentBrowserLoadingState.IDLE)
            assertTrue(viewport.updateBrowserState(thread, original, next))
            assertTrue(viewport.executeBrowserCommand(thread, WebViewPaneCommand.GoBack))
            assertEquals(AgentViewportPaneKind.ANDROID, viewport.state.value.visibleViewport?.pane?.kind)
            assertTrue(viewport.selectTask(thread, AgentViewportTaskId.Pane(AgentViewportPaneKind.BROWSER)))
            assertEquals(next, (viewport.state.value.visibleViewport?.pane as AgentViewportPane.Browser).browserState)
            assertEquals(listOf<WebViewPaneCommand>(WebViewPaneCommand.GoBack), calls)
            viewport.openBrowserSession(thread, BrowserSessionId("replacement"))
            assertFalse(viewport.executeBrowserCommand(thread, WebViewPaneCommand.Reload))
        }
    }

    @Test
    fun backgroundLinuxKeepsItsDeclaredChannelWithoutTakingForeground() {
        viewport.openWayland(thread)
        val calls = mutableListOf<WaylandAgentInput>()
        viewport.bindWaylandSession(
            AgentDisplayId.Default,
            createChannel = { error("测试无需创建连接") },
            createWireProxy = { error("测试无需创建代理") },
            dispatchAgentInput = { calls += it },
            readWindowSnapshot = { null },
            focusWindow = { false },
        ).use {
            viewport.openAndroidDisplay(thread)
            val input = WaylandAgentInput.Tap(0.5f, 0.5f)
            viewport.dispatchWaylandInput(thread, input)
            assertEquals(listOf(input), calls)
            assertEquals(AgentViewportPaneKind.ANDROID, viewport.state.value.visibleViewport?.pane?.kind)
        }
    }

    @Test
    fun backgroundAndroidCaptureDoesNotReadVisibleBrowserSnapshot(): Unit = runBlocking {
        var captures = 0
        viewport.openAndroidDisplay(thread)
        val android = object : AndroidDisplayControl {
            override suspend fun geometry() = AndroidDisplayGeometry("android", AndroidDisplayInfo(7, 1280, 720))
            override suspend fun launch(component: String) = Unit
            override suspend fun input(input: AndroidDisplayInput, geometryId: String) = Unit
        }
        val pane = viewport.state.value.workspaces.getValue(thread).pane as AgentViewportPane.Android
        assertEquals(AgentViewportViewModel.AndroidDisplayState.UNBOUND, viewport.androidDisplayState(thread))
        viewport.bindAndroidDisplay(thread, pane, android) { callback -> captures++; callback(null) }.use {
            viewport.openBrowserSession(thread, BrowserSessionId("browser"))
            viewport.ensureAndroidDisplay(thread, "Android 后台")
            assertEquals(AgentViewportViewModel.AndroidDisplayState.BOUND, viewport.androidDisplayState(thread))
            assertEquals(AgentViewportViewModel.AndroidDisplayState.CLOSED, viewport.androidDisplayState(AgentViewportThreadId("other")))
            assertSame(android, viewport.requireAndroidDisplay(thread))
            viewport.bindPaneSnapshot(thread) { error("Android 工具不能取前景浏览器画面") }.use {
                assertTrue(viewport.captureAndroidPaneSnapshot(thread) {})
                assertEquals(1, captures)
                assertEquals(AgentViewportPaneKind.BROWSER, viewport.state.value.visibleViewport?.pane?.kind)
            }
            viewport.removeThread(thread)
            assertEquals(AgentViewportViewModel.AndroidDisplayState.CLOSED, viewport.androidDisplayState(thread))
            assertFalse(viewport.captureAndroidPaneSnapshot(thread) {})
        }
    }
}
