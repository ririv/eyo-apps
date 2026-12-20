package com.ririv.infinity.agentviewport

import com.ririv.infinity.virtualdisplay.AndroidDisplayTask
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskLocation
import com.ririv.infinity.virtualdisplay.AndroidDisplayTasks
import com.ririv.infinity.browserdriver.BrowserSessionId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentViewportWindowTasksTest {
    @Test
    fun theFirstFreshAndroidTaskReadingCanOfferHandoffWithoutWaitingForPolling() {
        val original = AgentViewportPane.Android("Android")
        val active = AndroidDisplayTask(AndroidDisplayTaskId(30, 12), "QQ", icon = null)
        assertNull(original.primaryHandoffTask())
        val opened = original.observeTasks(AndroidDisplayTasks(listOf(active), active.id))
        assertEquals(active.id, opened.primaryHandoffTask())
        val moved = opened.observeTasks(AndroidDisplayTasks(listOf(active.copy(location = AndroidDisplayTaskLocation.PRIMARY)), null))
        assertNull(moved.primaryHandoffTask())
    }

    private val thread = AgentViewportThreadId("current")
    private val other = AgentViewportThreadId("other")
    private val viewModel = AgentViewportViewModel()

    @Test
    fun taskMenuUsesOnlyWindowsOfTheVisibleSession() {
        val first = window(1)
        val second = window(2)
        viewModel.openWayland(thread)
        viewModel.replaceDisplayWindows(AgentDisplayId.Default, listOf(first, window(3, other)))
        val only = requireNotNull(viewModel.state.value.visibleWindowTasks())
        assertEquals(listOf(linux(first)), only.windows.map { it.id })

        viewModel.replaceDisplayWindows(AgentDisplayId.Default, listOf(first, second, window(3, other)))
        val tasks = requireNotNull(viewModel.state.value.visibleWindowTasks())
        assertEquals(thread, tasks.threadId)
        assertEquals(listOf(linux(first), linux(second)), tasks.windows.map { it.id })
        assertEquals(linux(second), tasks.focused)
    }

    @Test
    fun switchingWindowsPreservesTheOuterViewportLayoutAndSession() {
        val first = window(1)
        val second = window(2)
        viewModel.openWayland(thread)
        viewModel.setLayout(thread, AgentViewportLayout.WINDOWED, AgentPanelState.CURRENT_TURN)
        viewModel.replaceDisplayWindows(AgentDisplayId.Default, listOf(first, second))
        val before = viewModel.state.value.visibleViewport
        viewModel.bindDisplayWindowActivator(AgentDisplayId.Default) { true }.use {
            assertTrue(viewModel.selectDisplayWindow(thread, first.id))
        }
        assertEquals(before, viewModel.state.value.visibleViewport)
        assertEquals(linux(first), viewModel.state.value.visibleWindowTasks()?.focused)
    }

    @Test
    fun recentChoicesKeepTheFocusedWindowAndSkipClosedWindows() {
        val windows = (1L..4L).map { window(it) }
        viewModel.openWayland(thread)
        viewModel.replaceDisplayWindows(AgentDisplayId.Default, windows)
        val tasks = requireNotNull(viewModel.state.value.visibleWindowTasks())
        val recent = emptyList<AgentViewportTaskId>()
            .withRecentWindow(linux(windows[0]))
            .withRecentWindow(linux(window(10)))
            .withRecentWindow(linux(windows[1]))
        assertEquals(
            listOf(linux(windows[0]), linux(windows[1]), linux(windows[3])),
            tasks.quickWindows(recent).map { it.id },
        )
    }

    @Test
    fun completedActivationDoesNotUpdateFocusAfterAnotherSessionTakesTheViewport() {
        val first = window(1)
        val second = window(2)
        val otherWindow = window(3, other)
        viewModel.openWayland(thread)
        viewModel.openWayland(other)
        viewModel.selectThread(thread)
        viewModel.replaceDisplayWindows(AgentDisplayId.Default, listOf(first, second, otherWindow))
        viewModel.bindDisplayWindowActivator(
            AgentDisplayId.Default,
            activate = { true },
            activateAndWait = {
                viewModel.selectThread(other)
                true
            },
        ).use {
            assertFalse(viewModel.selectDisplayWindow(thread, first.id))
        }
        assertEquals(otherWindow.id, viewModel.focusedDisplayWindow(other))
    }

    @Test
    fun mixedTasksShowLinuxWindowsIndividuallyAndSwitchInTheSameSmallWindow() {
        val linuxWindow = window(1)
        viewModel.openWayland(thread)
        viewModel.replaceDisplayWindows(AgentDisplayId.Default, listOf(linuxWindow, window(2, other)))
        viewModel.setLayout(thread, AgentViewportLayout.WINDOWED, AgentPanelState.CURRENT_TURN)
        viewModel.openBrowserSession(thread, com.ririv.infinity.browserdriver.BrowserSessionId("browser"))
        viewModel.openAndroidDisplay(thread)

        val tasks = requireNotNull(viewModel.state.value.visibleWindowTasks())
        val android = AgentViewportTaskId.Pane(AgentViewportPaneKind.ANDROID)
        val browser = AgentViewportTaskId.Pane(AgentViewportPaneKind.BROWSER)
        val bubbleOrder = listOf(android, browser, linux(linuxWindow))
        assertEquals(bubbleOrder, tasks.quickWindows(emptyList()).map { it.id })
        assertEquals(android, tasks.focused)
        val presentation = viewModel.state.value.workspaces.getValue(thread).presentation
        assertTrue(viewModel.selectTask(thread, browser))
        assertEquals(bubbleOrder, viewModel.state.value.visibleWindowTasks()?.quickWindows(listOf(browser))?.map { it.id })
        assertEquals(presentation, viewModel.state.value.workspaces.getValue(thread).presentation)
        viewModel.bindDisplayWindowActivator(AgentDisplayId.Default) { true }.use {
            assertTrue(viewModel.selectTask(thread, linux(linuxWindow)))
        }
        assertEquals(thread, viewModel.state.value.visibleViewport?.threadId)
        assertEquals(presentation, viewModel.state.value.workspaces.getValue(thread).presentation)
        assertEquals(linux(linuxWindow), viewModel.state.value.visibleWindowTasks()?.focused)
    }

    @Test
    fun minimizedDockOrdersForegroundThenRecentTasks() {
        val first = window(1)
        val second = window(2)
        val third = window(3)
        viewModel.openWayland(thread)
        viewModel.replaceDisplayWindows(AgentDisplayId.Default, listOf(first, second, third))
        val tasks = requireNotNull(viewModel.state.value.visibleWindowTasks())
        assertEquals(listOf(linux(third), linux(second), linux(first)),
            tasks.windowsByRecency(listOf(linux(second), linux(window(4)), linux(third))).map { it.id })
    }

    @Test fun androidAppsUseSeparateBubblesAndSwitchWithoutChangingViewportLayout() {
        val qq = AndroidDisplayTask(AndroidDisplayTaskId(107, 21), "QQ", null)
        val godot = AndroidDisplayTask(AndroidDisplayTaskId(107, 22), "Godot", null)
        val windows = listOf(qq, godot)
        viewModel.openAndroidDisplay(thread)
        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.WINDOWED, AgentPanelState.CURRENT_TURN))
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(windows, godot.id))
        val before = requireNotNull(viewModel.state.value.visibleWindowTasks())
        assertEquals(listOf("Godot", "QQ"), before.windowsByRecency(emptyList()).map { it.title })

        val presentation = viewModel.state.value.workspaces.getValue(thread).presentation
        viewModel.bindAndroidTasks(thread, close = { error("切换窗口不应关闭任务") }) { id ->
            assertEquals(qq.id, id)
            AndroidDisplayTasks(windows, qq.id)
        }.use {
            assertTrue(viewModel.selectTask(thread, AgentViewportTaskId.AndroidTask(qq.id)))
            assertEquals(presentation, viewModel.state.value.workspaces.getValue(thread).presentation)
            val after = requireNotNull(viewModel.state.value.visibleWindowTasks())
            assertEquals(listOf("QQ", "Godot"), after.windowsByRecency(emptyList()).map { it.title })
        }
    }

    @Test fun androidTaskFromAnotherSessionIsNotRoutedToTheCurrentDisplay() {
        val current = AndroidDisplayTask(AndroidDisplayTaskId(107, 33), "Current", null)
        val background = AndroidDisplayTask(AndroidDisplayTaskId(108, 34), "Other", null)
        viewModel.openAndroidDisplay(other)
        viewModel.updateAndroidTasks(other, AndroidDisplayTasks(listOf(background), background.id))
        viewModel.openAndroidDisplay(thread)
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(current), current.id))
        viewModel.bindAndroidTasks(thread, close = { error("切换窗口不应关闭任务") }) {
            error("不要激活其它副屏上的任务")
        }.use {
            assertFalse(viewModel.selectTask(thread, AgentViewportTaskId.AndroidTask(background.id)))
            assertEquals(listOf("Current"), viewModel.state.value.visibleWindowTasks()?.windows?.map { it.title })
        }
    }

    private fun linux(window: AgentDisplayWindowSnapshot) = AgentViewportTaskId.LinuxWindow(window.id)

    @Test
    fun closingBrowserKeepsTheAndroidPaneAndTheConversation() = runBlocking {
        viewModel.openAndroidDisplay(thread)
        val calculator = AndroidDisplayTask(AndroidDisplayTaskId(107, 21), "Calculator", null)
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(calculator), calculator.id))
        val binding = viewModel.bindAndroidTasks(thread, close = { error("关闭浏览器不应关闭 Android 任务") }) {
            error("关闭浏览器不应切换 Android 任务")
        }
        viewModel.openBrowserSession(thread, BrowserSessionId("browser"))
        binding.close()
        val visible = requireNotNull(viewModel.state.value.visibleViewport)
        assertTrue(viewModel.closeWindow(thread, requireNotNull(visible.closeTarget())))
        assertEquals(thread, viewModel.state.value.activeThreadId)
        assertEquals(AgentViewportPaneKind.ANDROID, viewModel.state.value.visibleViewport?.pane?.kind)
        assertEquals(AgentViewportTaskId.AndroidTask(calculator.id), viewModel.state.value.visibleWindowTasks()?.focused)
        assertEquals(listOf(AgentViewportPaneKind.ANDROID),
            viewModel.state.value.workspaces[thread]?.panes?.all?.map { it.kind })
    }

    @Test
    fun closingAndroidTaskKeepsSiblingAndDoesNotLeaveAnIntentionalCloseCard() = runBlocking {
        val calculator = AndroidDisplayTask(AndroidDisplayTaskId(107, 21), "Calculator", null)
        val godot = AndroidDisplayTask(AndroidDisplayTaskId(107, 22), "Godot", null)
        viewModel.openBrowserSession(thread, BrowserSessionId("browser"))
        viewModel.openAndroidDisplay(thread)
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(calculator, godot), godot.id))
        viewModel.bindAndroidTasks(thread, close = { target ->
            assertEquals(godot.id, target)
            AndroidDisplayTasks(listOf(calculator), calculator.id)
        }) { error("关闭窗口不应切换焦点") }.use {
            val visible = requireNotNull(viewModel.state.value.visibleViewport)
            assertTrue(viewModel.closeWindow(thread, requireNotNull(visible.closeTarget())))
            val pane = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Android
            assertTrue(pane.closedTasks.isEmpty())
            assertEquals(AgentViewportTaskId.AndroidTask(calculator.id), viewModel.state.value.visibleWindowTasks()?.focused)
            assertEquals(2, viewModel.state.value.workspaces[thread]?.panes?.all?.size)
        }
    }

    @Test fun aMovedBubbleNeverActivatesAnotherAndroidTask() {
        val calculator = AndroidDisplayTask(AndroidDisplayTaskId(107, 20), "Calculator", null)
        val settings = AndroidDisplayTask(AndroidDisplayTaskId(107, 21), "Settings", null)
        val moved = calculator.copy(location = AndroidDisplayTaskLocation.PRIMARY)
        val id = AgentViewportTaskId.AndroidTask(calculator.id)
        fun pane() = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Android
        viewModel.openAndroidDisplay(thread)
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(calculator, settings), settings.id))
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(moved, settings), settings.id))
        assertEquals(AgentViewportTaskId.AndroidTask(settings.id), viewModel.state.value.visibleWindowTasks()?.focused)
        assertNull(pane().selectedOffscreenTask)
        assertTrue(viewModel.selectTask(thread, id))
        assertEquals(id, viewModel.state.value.visibleWindowTasks()?.focused)
        assertEquals(AndroidViewportNotice.OnPrimary(calculator.id), pane().noticeFor(pane().selectedOffscreenTask))

        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(calculator, settings), calculator.id))
        assertNull(pane().selectedOffscreenTask)
        assertEquals(id, viewModel.state.value.visibleWindowTasks()?.focused)
    }

    @Test fun aConfirmedClosedTaskShowsItsOwnBubbleUntilDismissed() {
        val calculator = AndroidDisplayTask(AndroidDisplayTaskId(107, 20), "Calculator", null)
        val moved = calculator.copy(location = AndroidDisplayTaskLocation.PRIMARY)
        fun pane() = viewModel.state.value.visibleViewport?.pane as AgentViewportPane.Android
        viewModel.openAndroidDisplay(thread)
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(calculator), calculator.id))
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(listOf(moved), null))
        assertEquals(AndroidViewportNotice.OnPrimary(calculator.id), pane().noticeFor(pane().selectedOffscreenTask))
        viewModel.updateAndroidTasks(thread, AndroidDisplayTasks(emptyList(), null))
        assertEquals(AndroidViewportNotice.Closed(calculator.id), pane().noticeFor(pane().selectedOffscreenTask))
        assertEquals(listOf("Calculator"), viewModel.state.value.visibleWindowTasks()?.windows?.map { it.title })
        viewModel.dismissClosedAndroidTask(thread, calculator.id)
        assertEquals(listOf(AgentViewportTaskId.Pane(AgentViewportPaneKind.ANDROID)),
            viewModel.state.value.visibleWindowTasks()?.windows?.map { it.id })
    }

    @Test
    fun selectingWhileMinimizedChangesFocusWithoutRestoringTheWindow() {
        viewModel.openBrowserSession(thread, com.ririv.infinity.browserdriver.BrowserSessionId("browser"))
        viewModel.openAndroidDisplay(thread)
        val before = viewModel.state.value.workspaces.getValue(thread).panes.all.size
        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.MINIMIZED))
        val minimized = viewModel.state.value.webPresentation as AgentWebPresentation.Minimized
        assertEquals(AgentWebTaskType.ANDROID, minimized.task.type)
        assertEquals(AgentWebTaskType.BROWSER, minimized.rearTaskType)
        assertEquals(before, viewModel.state.value.visibleWindowTasks()?.windows?.size)
        val browser = AgentViewportTaskId.Pane(AgentViewportPaneKind.BROWSER)
        assertTrue(viewModel.selectTask(thread, browser))
        assertEquals(browser, viewModel.state.value.visibleWindowTasks()?.focused)
        assertEquals(AgentViewportLayout.MINIMIZED, viewModel.state.value.visibleViewport?.layout)
        assertEquals(AgentWebTaskType.BROWSER, (viewModel.state.value.webPresentation as AgentWebPresentation.Minimized).task.type)
        viewModel.selectThread(other)
        assertEquals(AgentWebPresentation.Full, viewModel.state.value.webPresentation)
        viewModel.selectThread(thread)
        assertEquals(AgentViewportLayout.MINIMIZED, viewModel.state.value.visibleViewport?.layout)
        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.WINDOWED))
        assertEquals(AgentViewportLayout.WINDOWED, viewModel.state.value.visibleViewport?.layout)
        assertEquals(browser, viewModel.state.value.visibleWindowTasks()?.focused)
        assertEquals(before, viewModel.state.value.workspaces.getValue(thread).panes.all.size)
    }

    private fun window(id: Long, owner: AgentViewportThreadId = thread) = AgentDisplayWindowSnapshot(
        id = AgentDisplayWindowId.X11(id),
        owner = AgentDisplayWindowOwner.Thread(owner),
        processId = AgentDisplayProcessId("process-$id"),
        platformPid = id.toInt(),
        title = "窗口 $id",
    )
}
