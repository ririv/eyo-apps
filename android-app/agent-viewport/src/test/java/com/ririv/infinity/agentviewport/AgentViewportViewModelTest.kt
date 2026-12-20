package com.ririv.infinity.agentviewport

import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.WebViewPaneCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentViewportViewModelTest {
    @Test
    fun androidDisconnectReturnsToChatAndOldCallbacksCannotCloseReopenedDisplay() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("reconnect")
        viewModel.openAndroidDisplay(thread)
        val first = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Android

        assertTrue(viewModel.loseAndroidDisplay(thread, first.instanceId))
        assertEquals(thread, viewModel.state.value.activeThreadId)
        assertEquals(AgentWebPresentation.Full, viewModel.state.value.webPresentation)

        viewModel.openAndroidDisplay(thread)
        val replacement = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Android
        assertNotEquals(first.instanceId, replacement.instanceId)
        assertFalse(viewModel.loseAndroidDisplay(thread, first.instanceId))
        assertEquals(replacement, viewModel.state.value.visibleViewport?.pane)
    }

    @Test
    fun androidDisconnectKeepsOtherPanesWithoutOpeningThemFullscreen() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("mixed")
        viewModel.openWayland(thread)
        viewModel.openAndroidDisplay(thread)
        val android = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Android
        val other = AgentViewportThreadId("other")
        viewModel.openDebugBrowser(other, "https://example.com")
        viewModel.selectThread(thread)

        assertTrue(viewModel.loseAndroidDisplay(thread, android.instanceId))
        val state = viewModel.state.value
        assertTrue(state.visibleViewport?.pane is AgentViewportPane.Wayland)
        assertEquals(AgentViewportLayout.MINIMIZED, state.visibleViewport?.layout)
        assertTrue(state.workspaces[other]?.pane is AgentViewportPane.DebugBrowser)
    }

    @Test
    fun waylandClipboardStartsEnabledAndKeepsEachSessionsChoiceOnReopen() {
        val viewModel = AgentViewportViewModel()
        val first = AgentViewportThreadId("first")
        val second = AgentViewportThreadId("second")
        fun visibleSharing() = (viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Wayland)
            .clipboardSharing

        viewModel.openWayland(first)
        assertEquals(AgentWaylandClipboardSharing.ENABLED, visibleSharing())
        viewModel.setWaylandClipboardSharing(first, AgentWaylandClipboardSharing.DISABLED)
        assertEquals(AgentWaylandClipboardSharing.DISABLED, visibleSharing())

        viewModel.openWayland(second)
        assertEquals(AgentWaylandClipboardSharing.ENABLED, visibleSharing())
        viewModel.openWayland(first)
        assertEquals(AgentWaylandClipboardSharing.DISABLED, visibleSharing())
        viewModel.setWaylandClipboardSharing(first, AgentWaylandClipboardSharing.ENABLED)
        assertEquals(AgentWaylandClipboardSharing.ENABLED, visibleSharing())
    }

    @Test
    fun browserReopenPreservesUserPanelButDoesNotInheritAndroidPanel() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("browser")
        viewModel.openAndroidDisplay(thread)
        viewModel.openBrowserSession(thread, BrowserSessionId("browser"))
        assertEquals(AgentPanelState.ICON, viewModel.state.value.visibleViewport?.panel)
        viewModel.setPanel(thread, AgentPanelState.CURRENT_TURN)
        viewModel.openBrowserSession(thread, BrowserSessionId("browser"))
        assertEquals(AgentPanelState.CURRENT_TURN, viewModel.state.value.visibleViewport?.panel)
    }

    @Test
    fun androidDisplayUsesTheSameWorkspacePanelsWithoutBecomingWayland() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("android")
        viewModel.openAndroidDisplay(thread)
        assertEquals(null, viewModel.waylandDisplayForThread(thread))
        assertTrue(viewModel.state.value.waylandDisplays.isEmpty())
        assertEquals(AgentWebPresentation.Workspace(thread, AgentPanelState.COMPOSER,
            AgentWebSurface.Android("Android 应用")), viewModel.state.value.webPresentation)
        viewModel.setPanel(thread, AgentPanelState.ICON)
        viewModel.selectThread(null)
        assertEquals(AgentWebPresentation.Full, viewModel.state.value.webPresentation)
        viewModel.selectThread(thread)
        viewModel.setPanel(thread, AgentPanelState.CURRENT_TURN)
        assertEquals(AgentPanelState.CURRENT_TURN, viewModel.state.value.visibleViewport?.panel)
    }

    @Test
    fun androidAndWaylandKeepDistinctPanesWhenSwitchingThreads() {
        val viewModel = AgentViewportViewModel()
        val android = AgentViewportThreadId("android")
        val wayland = AgentViewportThreadId("wayland")
        viewModel.openAndroidDisplay(android)
        viewModel.openWayland(wayland)
        viewModel.selectThread(android)
        assertTrue(viewModel.state.value.visibleViewport?.pane is AgentViewportPane.Android)
        viewModel.selectThread(wayland)
        assertTrue(viewModel.state.value.visibleViewport?.pane is AgentViewportPane.Wayland)
    }

    @Test
    fun inactiveWorkspacesRemainDiscoverableUntilRemoved() {
        val viewModel = AgentViewportViewModel()
        val first = AgentViewportThreadId("first")
        val second = AgentViewportThreadId("second")
        viewModel.openWayland(first)
        viewModel.openWayland(second)
        viewModel.selectThread(null)
        assertEquals(AgentWebPresentation.Full, viewModel.state.value.webPresentation)
        assertEquals(setOf(first, second), viewModel.state.value.workspaces.keys)
        viewModel.removeThread(first)
        assertEquals(setOf(second), viewModel.state.value.workspaces.keys)
    }

    @Test
    fun closingTheVisibleViewportReturnsToChatWithoutRemovingAnotherSessionsWorkspace() {
        val viewModel = AgentViewportViewModel()
        val background = AgentViewportThreadId("background")
        val visible = AgentViewportThreadId("visible")
        viewModel.openWayland(background)
        viewModel.openWayland(visible)
        viewModel.openDebugBrowser(visible, url = "https://example.com")

        assertTrue(viewModel.removeThread(visible))
        assertEquals(AgentWebPresentation.Full, viewModel.state.value.webPresentation)
        assertEquals(setOf(background), viewModel.state.value.workspaces.keys)
        viewModel.selectThread(background)
        assertEquals(background, viewModel.state.value.visibleViewport?.threadId)
    }

    @Test
    fun openBrowserBindsWorkspaceToThreadAndShowsBubble() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")

        viewModel.openBrowser(
            threadId = threadId,
            sessionId = BrowserSessionId("browser-1"),
            url = "https://example.com",
            title = "示例",
        )

        assertEquals(
            AgentViewportState(
                activeThreadId = threadId,
                workspaces = mapOf(
                    threadId to AgentViewportWorkspace(
                        pane = AgentViewportPane.Browser(
                            sessionId = BrowserSessionId("browser-1"),
                            initialContent = AgentBrowserInitialContent.Url("https://example.com"),
                            title = "示例",
                            browserState = initialBrowserState("https://example.com"),
                        ),
                        presentation = AgentViewportPresentation(
                            panel = AgentPanelState.ICON,
                        ),
                    ),
                ),
            ),
            viewModel.state.value,
        )
    }

    @Test
    fun openBrowserSessionCreatesAnEmptyPageWithoutStartingNavigation() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")

        viewModel.openBrowserSession(
            threadId = threadId,
            sessionId = BrowserSessionId("browser-1"),
        )

        assertEquals(
            AgentViewportPane.Browser(
                sessionId = BrowserSessionId("browser-1"),
                initialContent = AgentBrowserInitialContent.Empty,
                title = "浏览器",
                browserState = AgentBrowserState(
                    url = "about:blank",
                    canGoBack = false,
                    canGoForward = false,
                    loadingState = AgentBrowserLoadingState.IDLE,
                ),
            ),
            viewModel.state.value.visibleViewport?.pane,
        )
    }

    @Test
    fun openDebugBrowserCreatesUnboundBrowserPane() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")

        viewModel.openDebugBrowser(
            threadId = threadId,
            url = "file:///android_asset/agent-viewport-debug.html",
        )

        assertEquals(
            AgentViewportPane.DebugBrowser(
                url = "file:///android_asset/agent-viewport-debug.html",
                title = "副屏调试",
                browserState = initialBrowserState("file:///android_asset/agent-viewport-debug.html"),
            ),
            viewModel.state.value.visibleViewport?.pane,
        )
    }

    @Test
    fun switchingThreadsRestoresEachWorkspacePanel() {
        val viewModel = AgentViewportViewModel()
        val firstThread = AgentViewportThreadId("thread-1")
        val secondThread = AgentViewportThreadId("thread-2")
        viewModel.openWayland(firstThread, "桌面一")
        viewModel.setPanel(firstThread, AgentPanelState.CURRENT_TURN)
        viewModel.openWayland(secondThread, "桌面二")

        viewModel.selectThread(firstThread)

        assertEquals(
            VisibleAgentViewport(
                threadId = firstThread,
                pane = AgentViewportPane.Wayland(
                    displayId = AgentDisplayId.Default,
                    title = "桌面一",
                ),
                panel = AgentPanelState.CURRENT_TURN,
                layout = AgentViewportLayout.FULLSCREEN,
                inputPolicy = AgentInputPolicy.CaptureAll,
            ),
            viewModel.state.value.visibleViewport,
        )
        assertEquals(2, viewModel.state.value.workspaces.size)
        assertEquals(
            mapOf(
                AgentDisplayId.Default to AgentWaylandDisplay(
                    id = AgentDisplayId.Default,
                    title = "共享副屏",
                ),
            ),
            viewModel.state.value.waylandDisplays,
        )
    }

    @Test
    fun windowedPresentationKeepsPaneAndPanelAcrossFullscreenAndBack() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("thread")
        viewModel.openDebugBrowser(thread, "file:///android_asset/agent-viewport-debug.html")
        viewModel.setPanel(thread, AgentPanelState.CURRENT_TURN)
        val pane = viewModel.state.value.visibleViewport?.pane

        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.WINDOWED))
        val windowed = viewModel.state.value.webPresentation as AgentWebPresentation.Windowed
        assertEquals(thread, windowed.threadId)
        assertEquals(AgentPanelState.CURRENT_TURN, windowed.panel)
        assertEquals(pane, viewModel.state.value.visibleViewport?.pane)

        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.FULLSCREEN))
        assertEquals(AgentPanelState.CURRENT_TURN, viewModel.state.value.visibleViewport?.panel)
        assertEquals(pane, viewModel.state.value.visibleViewport?.pane)
        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.WINDOWED))
        assertFalse(viewModel.handleBack())
        assertEquals(windowed, viewModel.state.value.webPresentation)
        assertEquals(pane, viewModel.state.value.workspaces[thread]?.pane)
    }

    @Test
    fun inputPolicyUpdatesOnlyItsBoundWorkspace() {
        val viewModel = AgentViewportViewModel()
        val firstThread = AgentViewportThreadId("thread-1")
        val missingThread = AgentViewportThreadId("thread-missing")
        val policy = AgentInputPolicy.Regions(
            listOf(AgentInputRegion(0.1f, 0.2f, 0.8f, 0.9f)),
        )
        viewModel.openWayland(firstThread)

        assertTrue(viewModel.setInputPolicy(firstThread, policy))
        assertEquals(policy, viewModel.state.value.visibleViewport?.inputPolicy)
        assertFalse(viewModel.setInputPolicy(missingThread, AgentInputPolicy.CaptureAll))
        assertEquals(policy, viewModel.state.value.visibleViewport?.inputPolicy)
    }

    @Test
    fun reopeningAVisibleWorkspacePreservesTheMountedChatInputRegions() {
        val thread = AgentViewportThreadId("reopen")
        val policy = AgentInputPolicy.Regions(listOf(AgentInputRegion(0f, 0.9f, 1f, 1f)))
        val openers: List<(AgentViewportViewModel) -> Unit> = listOf(
            { it.openAndroidDisplay(thread) },
            { it.openWayland(thread) },
            { it.openBrowserSession(thread, BrowserSessionId("browser")) },
        )
        for (open in openers) {
            val viewModel = AgentViewportViewModel()
            open(viewModel)
            viewModel.setInputPolicy(thread, policy)
            open(viewModel)
            assertEquals(policy, viewModel.state.value.visibleViewport?.inputPolicy)
            assertEquals(AgentTouchTarget.SECONDARY_SCREEN,
                requireNotNull(viewModel.state.value.visibleViewport).inputPolicy.resolveTarget(0.5f, 0.5f))
        }
    }

    @Test
    fun backMovesThroughPanelStatesBeforeShrinkingWorkspace() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")
        viewModel.openWayland(threadId)
        viewModel.setPanel(threadId, AgentPanelState.CURRENT_TURN)

        assertTrue(viewModel.handleBack())
        assertEquals(AgentPanelState.COMPOSER, viewModel.state.value.visibleViewport?.panel)
        assertTrue(viewModel.handleBack())
        assertEquals(AgentPanelState.ICON, viewModel.state.value.visibleViewport?.panel)
        assertTrue(viewModel.handleBack())
        assertEquals(AgentViewportLayout.WINDOWED, viewModel.state.value.visibleViewport?.layout)
        assertFalse(viewModel.handleBack())
    }

    @Test
    fun removingActiveThreadRemovesItsWorkspaceAndSelection() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")
        viewModel.openWayland(threadId)

        assertTrue(viewModel.removeThread(threadId))

        assertEquals(
            AgentViewportState(
                waylandDisplays = mapOf(
                    AgentDisplayId.Default to AgentWaylandDisplay(
                        id = AgentDisplayId.Default,
                        title = "共享副屏",
                    ),
                ),
            ),
            viewModel.state.value,
        )
    }

    @Test
    fun inactiveWorkspaceKeepsItsPaneAndReportsMainChatPresentation() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")
        val pane = AgentViewportPane.Wayland(
            displayId = AgentDisplayId.Default,
            title = "Linux 桌面",
        )
        viewModel.openWayland(threadId)

        viewModel.selectThread(null)

        assertEquals(
            AgentViewportWorkspace(
                pane = pane,
                presentation = AgentViewportPresentation(AgentPanelState.COMPOSER),
            ),
            viewModel.state.value.workspaces[threadId],
        )
        assertEquals(AgentWebPresentation.Full, viewModel.state.value.webPresentation)
    }

    @Test
    fun browserStateUpdatesItsWebSurfaceWithoutChangingRequestedUrl() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread-1")
        viewModel.openBrowser(
            threadId = threadId,
            sessionId = BrowserSessionId("browser-1"),
            url = "https://example.com/start",
        )
        val browserState = AgentBrowserState(
            url = "https://example.com/next",
            canGoBack = true,
            canGoForward = false,
            loadingState = AgentBrowserLoadingState.IDLE,
        )

        val boundPane = requireNotNull(viewModel.state.value.visibleViewport).pane
        assertTrue(viewModel.updateBrowserState(threadId, boundPane, browserState))

        val pane = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Browser
        assertEquals(
            AgentBrowserInitialContent.Url("https://example.com/start"),
            pane.initialContent,
        )
        assertEquals(browserState, pane.browserState)
        assertEquals(
            AgentWebSurface.Browser(title = "浏览器", state = browserState),
            (viewModel.state.value.webPresentation as AgentWebPresentation.Workspace).surface,
        )
    }

    @Test
    fun browserCommandsOnlyReachTheBoundBrowserWorkspace() {
        val viewModel = AgentViewportViewModel()
        val browserThread = AgentViewportThreadId("browser-thread")
        val waylandThread = AgentViewportThreadId("wayland-thread")
        val commands = mutableListOf<WebViewPaneCommand>()
        viewModel.openBrowser(
            threadId = browserThread,
            sessionId = BrowserSessionId("browser-1"),
            url = "https://example.com",
        )
        viewModel.openWayland(waylandThread)
        val boundPane = viewModel.state.value.workspaces.getValue(browserThread).pane
        val binding = viewModel.bindBrowserControl(browserThread, boundPane) { command ->
            commands += command
            true
        }

        assertTrue(viewModel.executeBrowserCommand(browserThread, WebViewPaneCommand.GoBack))
        assertFalse(viewModel.executeBrowserCommand(waylandThread, WebViewPaneCommand.Reload))
        assertEquals(listOf(WebViewPaneCommand.GoBack), commands)

        binding.close()
        assertFalse(viewModel.executeBrowserCommand(browserThread, WebViewPaneCommand.GoForward))
    }

    @Test
    fun reopeningWaylandPreservesSharedWindowsAndOtherWorkspaces() {
        val viewModel = AgentViewportViewModel()
        val firstThread = AgentViewportThreadId("first")
        val secondThread = AgentViewportThreadId("second")
        val windowId = AgentDisplayWindowId.Wayland(1)
        viewModel.openWayland(firstThread)
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(
                AgentDisplayWindowSnapshot(
                    id = windowId,
                    owner = AgentDisplayWindowOwner.Thread(firstThread),
                    processId = AgentDisplayProcessId("process"),
                    platformPid = 101,
                    title = "已有窗口",
                ),
            ),
        )
        val windows = viewModel.state.value.waylandDisplays.getValue(AgentDisplayId.Default).windows
        viewModel.openWayland(secondThread)
        viewModel.setPanel(secondThread, AgentPanelState.ICON)
        val secondWorkspace = viewModel.state.value.workspaces.getValue(secondThread)
        viewModel.openBrowserSession(firstThread, BrowserSessionId("browser"))

        viewModel.openWayland(firstThread)

        assertEquals(setOf(AgentDisplayId.Default), viewModel.state.value.waylandDisplays.keys)
        assertEquals(
            windows,
            viewModel.state.value.waylandDisplays.getValue(AgentDisplayId.Default).windows,
        )
        assertEquals(windowId, viewModel.focusedDisplayWindow(firstThread))
        assertEquals(secondWorkspace, viewModel.state.value.workspaces.getValue(secondThread))
    }

    @Test
    fun commandWindowIsRecordedWithDisplayOwnerAndBothProcessIds() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread")
        val processId = AgentDisplayProcessId("command-process")
        val windowId = AgentDisplayWindowId.X11(0x400003)
        viewModel.openWayland(threadId)

        assertTrue(
            viewModel.replaceDisplayWindows(
                displayId = AgentDisplayId.Default,
                windows = listOf(
                    AgentDisplayWindowSnapshot(
                        id = windowId,
                        owner = AgentDisplayWindowOwner.Thread(threadId),
                        processId = processId,
                        platformPid = 21715,
                        title = "about:blank - Chromium",
                    ),
                ),
            ),
        )

        assertEquals(
            AgentDisplayWindow(
                id = windowId,
                owner = AgentDisplayWindowOwner.Thread(threadId),
                process = AgentDisplayWindowProcess(
                    commandId = processId,
                    platformPid = 21715,
                ),
                title = "about:blank - Chromium",
            ),
            viewModel.state.value.waylandDisplays
                .getValue(AgentDisplayId.Default)
                .windows
                .getValue(windowId),
        )
    }

    @Test
    fun replacingOneProcessWindowsKeepsOtherProcessesAndOpeningAnotherThreadKeepsInventory() {
        val viewModel = AgentViewportViewModel()
        val firstThread = AgentViewportThreadId("first-thread")
        val secondThread = AgentViewportThreadId("second-thread")
        val firstProcess = AgentDisplayProcessId("first-process")
        val secondProcess = AgentDisplayProcessId("second-process")
        val firstWindow = AgentDisplayWindowSnapshot(
            id = AgentDisplayWindowId.X11(100),
            owner = AgentDisplayWindowOwner.Thread(firstThread),
            processId = firstProcess,
            platformPid = 1000,
            title = "第一个窗口",
        )
        val secondWindow = AgentDisplayWindowSnapshot(
            id = AgentDisplayWindowId.X11(200),
            owner = AgentDisplayWindowOwner.Thread(secondThread),
            processId = secondProcess,
            platformPid = 2000,
            title = "第二个窗口",
        )
        viewModel.openWayland(firstThread)
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(firstWindow),
        )
        viewModel.openWayland(secondThread)
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(firstWindow, secondWindow),
        )

        val windows = viewModel.state.value.waylandDisplays
            .getValue(AgentDisplayId.Default)
            .windows
        assertEquals(setOf(firstWindow.id, secondWindow.id), windows.keys)
        assertEquals(
            AgentDisplayWindowFocus.Focused(secondWindow.id),
            viewModel.state.value.waylandDisplays
                .getValue(AgentDisplayId.Default)
                .focus,
        )

        viewModel.selectThread(firstThread)

        assertEquals(
            AgentDisplayWindowFocus.Focused(firstWindow.id),
            viewModel.state.value.waylandDisplays
                .getValue(AgentDisplayId.Default)
                .focus,
        )

        assertTrue(
            viewModel.replaceDisplayWindows(
                AgentDisplayId.Default,
                listOf(secondWindow),
            ),
        )
        assertEquals(
            setOf(secondWindow.id),
            viewModel.state.value.waylandDisplays
                .getValue(AgentDisplayId.Default)
                .windows
                .keys,
        )
        assertEquals(
            AgentDisplayWindowFocus.Empty,
            viewModel.state.value.waylandDisplays
                .getValue(AgentDisplayId.Default)
                .focus,
        )
    }

    @Test
    fun activeThreadRestoresItsOwnedWindowThroughBoundActivator() {
        val viewModel = AgentViewportViewModel()
        val firstThread = AgentViewportThreadId("first-thread")
        val secondThread = AgentViewportThreadId("second-thread")
        val firstWindow = AgentDisplayWindowId.X11(100)
        val secondWindow = AgentDisplayWindowId.X11(200)
        val activations = mutableListOf<AgentDisplayWindowFocus>()
        viewModel.openWayland(firstThread)
        val firstSnapshot = AgentDisplayWindowSnapshot(
            id = firstWindow,
            owner = AgentDisplayWindowOwner.Thread(firstThread),
            processId = AgentDisplayProcessId("first-process"),
            platformPid = 1000,
            title = "第一个窗口",
        )
        val secondSnapshot = AgentDisplayWindowSnapshot(
            id = secondWindow,
            owner = AgentDisplayWindowOwner.Thread(secondThread),
            processId = AgentDisplayProcessId("second-process"),
            platformPid = 2000,
            title = "第二个窗口",
        )
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(firstSnapshot),
        )
        viewModel.openWayland(secondThread)
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(firstSnapshot, secondSnapshot),
        )
        val binding = viewModel.bindDisplayWindowActivator(AgentDisplayId.Default) { focus ->
            activations += focus
            true
        }

        viewModel.selectThread(firstThread)
        assertTrue(viewModel.selectDisplayWindow(firstThread, firstWindow))

        assertEquals(
            listOf(
                AgentDisplayWindowFocus.Focused(secondWindow),
                AgentDisplayWindowFocus.Focused(firstWindow),
                AgentDisplayWindowFocus.Focused(firstWindow),
            ),
            activations,
        )
        binding.close()
    }

    @Test
    fun explicitWindowSelectionUsesOwnedWindowAndWaitsForActivationResult() {
        val viewModel = AgentViewportViewModel()
        val currentThread = AgentViewportThreadId("current")
        val otherThread = AgentViewportThreadId("other")
        val currentWindow = AgentDisplayWindowId.X11(0x400001)
        val otherWindow = AgentDisplayWindowId.X11(0x600001)
        viewModel.openWayland(currentThread)
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(
                AgentDisplayWindowSnapshot(
                    id = currentWindow,
                    owner = AgentDisplayWindowOwner.Thread(currentThread),
                    processId = AgentDisplayProcessId("current-process"),
                    platformPid = 101,
                    title = "current-window",
                ),
                AgentDisplayWindowSnapshot(
                    id = otherWindow,
                    owner = AgentDisplayWindowOwner.Thread(otherThread),
                    processId = AgentDisplayProcessId("other-process"),
                    platformPid = 202,
                    title = "other-window",
                ),
            ),
        )
        val synchronousActivations = mutableListOf<AgentDisplayWindowFocus>()
        val binding = viewModel.bindDisplayWindowActivator(
            displayId = AgentDisplayId.Default,
            activate = { true },
            activateAndWait = { focus ->
                synchronousActivations += focus
                true
            },
        )

        assertEquals(listOf(currentWindow), viewModel.displayWindows(currentThread).map { it.id })
        assertFalse(viewModel.selectDisplayWindow(currentThread, otherWindow))
        assertTrue(viewModel.selectDisplayWindow(currentThread, currentWindow))
        assertEquals(currentWindow, viewModel.focusedDisplayWindow(currentThread))
        assertEquals(
            listOf(AgentDisplayWindowFocus.Focused(currentWindow)),
            synchronousActivations,
        )
        binding.close()
    }

    @Test
    fun failedExplicitWindowActivationDoesNotChangeFocusedWindow() {
        val viewModel = AgentViewportViewModel()
        val threadId = AgentViewportThreadId("thread")
        val firstWindow = AgentDisplayWindowId.X11(11)
        val secondWindow = AgentDisplayWindowId.X11(22)
        viewModel.openWayland(threadId)
        viewModel.replaceDisplayWindows(
            AgentDisplayId.Default,
            listOf(
                AgentDisplayWindowSnapshot(
                    id = firstWindow,
                    owner = AgentDisplayWindowOwner.Thread(threadId),
                    processId = AgentDisplayProcessId("first"),
                    platformPid = 101,
                    title = "first",
                ),
                AgentDisplayWindowSnapshot(
                    id = secondWindow,
                    owner = AgentDisplayWindowOwner.Thread(threadId),
                    processId = AgentDisplayProcessId("second"),
                    platformPid = 202,
                    title = "second",
                ),
            ),
        )
        val originalFocus = viewModel.focusedDisplayWindow(threadId)
        val binding = viewModel.bindDisplayWindowActivator(
            displayId = AgentDisplayId.Default,
            activate = { true },
            activateAndWait = { false },
        )

        assertFalse(viewModel.selectDisplayWindow(threadId, firstWindow))
        assertEquals(originalFocus, viewModel.focusedDisplayWindow(threadId))
        binding.close()
    }

    private fun initialBrowserState(url: String): AgentBrowserState {
        return AgentBrowserState(
            url = url,
            canGoBack = false,
            canGoForward = false,
            loadingState = AgentBrowserLoadingState.LOADING,
        )
    }
}
