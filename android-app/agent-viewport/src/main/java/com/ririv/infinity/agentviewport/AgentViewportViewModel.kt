package com.ririv.infinity.agentviewport

import com.ririv.infinity.guibridge.WaylandAgentInput
import com.ririv.infinity.guibridge.WaylandWireProxy
import androidx.lifecycle.ViewModel
import android.graphics.Bitmap
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.WebViewPaneCommand
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import com.ririv.infinity.virtualdisplay.AndroidDisplayControl

class AgentViewportViewModel : ViewModel(), AgentDisplayWindowRegistry {
    val chrome = com.ririv.infinity.viewportchrome.ViewportChromeCoordinator()
    private val _state = MutableStateFlow(AgentViewportState())
    val state: StateFlow<AgentViewportState> = _state.asStateFlow()
    private val _browserToolbarAppearance = MutableStateFlow<AgentBrowserToolbarAppearance?>(null)
    val browserToolbarAppearance = _browserToolbarAppearance.asStateFlow()

    fun configureBrowserToolbar(appearance: AgentBrowserToolbarAppearance) {
        _browserToolbarAppearance.value = appearance
    }

    private val browserControls = ConcurrentHashMap<Pair<AgentViewportThreadId, AgentViewportPaneKind>, BrowserControlBinding>()
    private val paneSnapshotCaptures = ConcurrentHashMap<AgentViewportThreadId, PaneSnapshotCapture>()
    private val displayWindowActivators = ConcurrentHashMap<AgentDisplayId, WindowActivatorBinding>()
    private data class VncBinding(val instanceId: UUID, val control: VncDisplayPane)
    private val vncBindings = ConcurrentHashMap<AgentViewportThreadId, VncBinding>()
    internal sealed interface VncOwner {
        data object Application : VncOwner
        data class Conversation(val threadId: AgentViewportThreadId) : VncOwner
    }

    internal data class VncRequest(val pane: AgentViewportPane.Vnc, val control: VncDisplayPane)
    internal val vncRequests = MutableStateFlow<Map<VncOwner, VncRequest>>(emptyMap())
    private val waylandSessions = WaylandSessionRegistry()
    private class AndroidDisplayBinding(
        val instanceId: UUID,
        val control: AndroidDisplayControl,
        val capture: (callback: (Bitmap?) -> Unit) -> Unit,
    )
    private val androidDisplayBindings = MutableStateFlow<Map<AgentViewportThreadId, AndroidDisplayBinding>>(emptyMap())
    private class AndroidTaskBinding(
        val focus: (com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId) -> com.ririv.infinity.virtualdisplay.AndroidDisplayTasks?,
        val close: (com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId) -> com.ririv.infinity.virtualdisplay.AndroidDisplayTasks?,
    )
    private val androidTaskBindings = ConcurrentHashMap<AgentViewportThreadId, AndroidTaskBinding>()

    internal class FrameTraceRequest(val threadId: AgentViewportThreadId)
    internal val viewportFrameTrace = MutableStateFlow<FrameTraceRequest?>(null)

    fun beginViewportFrameTrace(threadId: AgentViewportThreadId) {
        require(state.value.visibleViewport?.threadId == threadId) { "须先打开待测副屏" }
        viewportFrameTrace.value = FrameTraceRequest(threadId)
    }

    internal fun bindAndroidTasks(
        threadId: AgentViewportThreadId,
        close: (com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId) -> com.ririv.infinity.virtualdisplay.AndroidDisplayTasks?,
        focus: (com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId) -> com.ririv.infinity.virtualdisplay.AndroidDisplayTasks?,
    ): AutoCloseable {
        val binding = AndroidTaskBinding(focus, close)
        androidTaskBindings[threadId] = binding
        return AutoCloseable {
            // 控制绑定可能随气泡切换重新挂载，任务快照属于副屏实例，不属于这次绑定。
            // 清空同一实例的快照会丢掉焦点，而任务列表不变时观察流不会重新发出它。
            androidTaskBindings.remove(threadId, binding)
        }
    }

    internal fun updateAndroidTasks(
        threadId: AgentViewportThreadId, tasks: com.ririv.infinity.virtualdisplay.AndroidDisplayTasks, instanceId: UUID? = null,
    ) {
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            val pane = workspace.panes[AgentViewportPaneKind.ANDROID] as? AgentViewportPane.Android ?: return@update state
            if ((instanceId != null && pane.instanceId != instanceId) || pane.tasks == tasks) return@update state
            val next = pane.observeTasks(tasks)
            state.copy(workspaces = state.workspaces + (threadId to workspace.copy(panes = workspace.panes.update(next))))
        }
    }

    fun setAndroidTaskIcon(
        threadId: AgentViewportThreadId, id: com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId, icon: Bitmap?,
    ) {
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            val pane = workspace.panes[AgentViewportPaneKind.ANDROID] as? AgentViewportPane.Android ?: return@update state
            if (pane.taskIcons[id] === icon) return@update state
            val icons = if (icon == null) pane.taskIcons - id else pane.taskIcons + (id to icon)
            state.copy(workspaces = state.workspaces + (threadId to workspace.copy(panes = workspace.panes.update(pane.copy(taskIcons = icons)))))
        }
    }

    fun openAndroidDisplay(threadId: AgentViewportThreadId, title: String = "Android 应用") {
        require(title.isNotBlank()) { "副屏标题不能为空" }
        showWorkspace(threadId, AgentViewportPane.Android(title))
    }

    fun ensureAndroidDisplay(threadId: AgentViewportThreadId, title: String) {
        require(title.isNotBlank()) { "副屏标题不能为空" }
        showWorkspace(threadId, AgentViewportPane.Android(title), keepExistingInBackground = true)
    }

    fun bindAndroidDisplay(
        threadId: AgentViewportThreadId,
        pane: AgentViewportPane.Android,
        control: AndroidDisplayControl,
        capture: (callback: (Bitmap?) -> Unit) -> Unit,
    ): AutoCloseable {
        val binding = AndroidDisplayBinding(pane.instanceId, control, capture)
        androidDisplayBindings.update {
            if (_state.value.androidPane(threadId)?.instanceId == pane.instanceId) it + (threadId to binding) else it
        }
        return AutoCloseable {
            // 旧 Pane 的卸载可能晚于新 Pane 的绑定，只撤销自己登记的那一项。
            androidDisplayBindings.update { if (it[threadId] === binding) it - threadId else it }
        }
    }

    enum class AndroidDisplayState { CLOSED, UNBOUND, BOUND }

    fun androidDisplayState(threadId: AgentViewportThreadId): AndroidDisplayState {
        val pane = state.value.androidPane(threadId) ?: return AndroidDisplayState.CLOSED
        return if (androidDisplayBindings.value[threadId]?.instanceId == pane.instanceId)
            AndroidDisplayState.BOUND else AndroidDisplayState.UNBOUND
    }

    suspend fun requireAndroidDisplay(threadId: AgentViewportThreadId): AndroidDisplayControl {
        val instance = checkNotNull(_state.value.androidPane(threadId)) {
            "请先打开目标会话的 Android 副屏；不能操作其它会话或手机主屏"
        }
        val binding = withTimeout(10000) {
            // 正在等首次绑定的调用也属于原实例，不能等到重开后落到新显示器上。
            combine(state, androidDisplayBindings) { snapshot, bindings ->
                check(snapshot.androidPane(threadId)?.instanceId == instance.instanceId) {
                    "Android 副屏已释放，请重新打开"
                }
                bindings[threadId]?.takeIf { it.instanceId == instance.instanceId }
            }.mapNotNull { it }.first()
        }
        check(androidDisplayBindings.value[threadId] === binding) { "目标 Android 副屏已释放" }
        return binding.control
    }

    private fun AgentViewportState.androidPane(threadId: AgentViewportThreadId) =
        workspaces[threadId]?.panes?.get(AgentViewportPaneKind.ANDROID) as? AgentViewportPane.Android

    /** Removes only the lost native display, never a replacement or another pane. */
    internal fun loseAndroidDisplay(threadId: AgentViewportThreadId, instanceId: UUID): Boolean {
        val previous = _state.getAndUpdate { current ->
            if (current.androidPane(threadId)?.instanceId != instanceId) return@getAndUpdate current
            val workspace = current.workspaces.getValue(threadId)
            val panes = workspace.panes.remove(AgentViewportPaneKind.ANDROID)
            if (panes == null) return@getAndUpdate current.copy(workspaces = current.workspaces - threadId)
            val presentation = if (workspace.pane is AgentViewportPane.Android) {
                // 返回聊天，保留其它任务的气泡，不把其它类型悄悄切换到屏幕前台。
                workspace.presentation.copy(layout = AgentViewportLayout.MINIMIZED)
            } else workspace.presentation
            current.copy(workspaces = current.workspaces + (threadId to workspace.copy(
                panes = panes, presentation = presentation,
            )))
        }
        androidDisplayBindings.update {
            if (it[threadId]?.instanceId == instanceId) it - threadId else it
        }
        val visible = previous.visibleViewport
        return visible?.threadId == threadId &&
            (visible.pane as? AgentViewportPane.Android)?.instanceId == instanceId
    }

    fun openBrowserSession(
        threadId: AgentViewportThreadId,
        sessionId: BrowserSessionId,
        title: String = "浏览器",
    ) {
        val current = _state.value.workspaces[threadId]?.panes?.get(AgentViewportPaneKind.BROWSER)
            as? AgentViewportPane.Browser
        check(current?.sessionId != sessionId ||
            current.browserState.loadingState != AgentBrowserLoadingState.DISCONNECTED
        ) { "Browser disconnected. Close this browser window and open a new one." }
        showBrowser(
            threadId = threadId,
            sessionId = sessionId,
            initialContent = AgentBrowserInitialContent.Empty,
            title = title,
        )
    }

    internal fun removeFailedBrowserSession(threadId: AgentViewportThreadId, sessionId: BrowserSessionId) {
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            val browser = workspace.panes[AgentViewportPaneKind.BROWSER] as? AgentViewportPane.Browser
            if (browser?.sessionId != sessionId) return@update state
            val panes = workspace.panes.remove(AgentViewportPaneKind.BROWSER)
            if (panes == null) state.copy(workspaces = state.workspaces - threadId)
            else state.copy(workspaces = state.workspaces + (threadId to workspace.copy(panes = panes)))
        }
    }

    fun openBrowser(
        threadId: AgentViewportThreadId,
        sessionId: BrowserSessionId,
        url: String,
        title: String = "浏览器",
    ) {
        require(url.isNotBlank()) { "url 不能为空" }
        showBrowser(
            threadId = threadId,
            sessionId = sessionId,
            initialContent = AgentBrowserInitialContent.Url(url),
            title = title,
        )
    }

    fun openWayland(
        threadId: AgentViewportThreadId,
        title: String = "Linux 桌面",
    ) {
        require(title.isNotBlank()) { "副屏标题不能为空" }
        val displayId = AgentDisplayId.Default
        waylandSessions.declare(displayId, threadId)
        _state.update { state ->
            val workspace = state.workspaces[threadId]
            val existingPane = workspace?.panes?.get(AgentViewportPaneKind.WAYLAND) as? AgentViewportPane.Wayland
            val pane = existingPane?.copy(title = title) ?: AgentViewportPane.Wayland(displayId, title)
            val display = state.waylandDisplays[displayId] ?: AgentWaylandDisplay(
                id = displayId,
                title = "共享副屏",
            )
            state.copy(
                activeThreadId = threadId,
                workspaces = state.workspaces + (
                    threadId to openWorkspacePane(workspace, pane)
                ),
                waylandDisplays = state.waylandDisplays + (displayId to display),
            ).focusWindowFor(threadId)
        }
        activateVisibleWindow(displayId)
    }

    fun setWaylandClipboardSharing(
        threadId: AgentViewportThreadId,
        sharing: AgentWaylandClipboardSharing,
    ) {
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            val pane = workspace.panes[AgentViewportPaneKind.WAYLAND] as? AgentViewportPane.Wayland ?: return@update state
            state.copy(workspaces = state.workspaces + (
                threadId to workspace.copy(panes = workspace.panes.update(pane.copy(clipboardSharing = sharing)))
            ))
        }
    }

    fun bindWaylandSession(
        displayId: AgentDisplayId,
        createChannel: () -> android.os.ParcelFileDescriptor,
        createWireProxy: (Long) -> WaylandWireProxy,
        dispatchAgentInput: (WaylandAgentInput) -> Unit,
        readWindowSnapshot: () -> String?,
        focusWindow: (Int) -> Boolean,
    ): AutoCloseable = waylandSessions.bind(
        displayId,
        createChannel,
        createWireProxy,
        dispatchAgentInput,
        readWindowSnapshot,
        focusWindow,
    )

    fun dispatchWaylandInput(
        threadId: AgentViewportThreadId,
        input: WaylandAgentInput,
    ) {
        val state = _state.value
        check(state.activeThreadId == threadId) { "共享 Linux 副屏由另一个会话使用" }
        val displayId = state.displayIdForThread(threadId) ?: error("当前会话没有 Wayland 副屏")
        waylandSessions.dispatchAgentInput(displayId, threadId, input)
    }

    fun readWaylandWindowSnapshot(threadId: AgentViewportThreadId): String? {
        val displayId = waylandDisplayForThread(threadId)
            ?: error("当前会话没有 Wayland 副屏")
        return waylandSessions.readWindowSnapshot(displayId, threadId)
    }

    fun focusWaylandWindow(threadId: AgentViewportThreadId, surfaceId: Int): Boolean {
        val displayId = waylandDisplayForThread(threadId)
            ?: error("当前会话没有 Wayland 副屏")
        return waylandSessions.focusWindow(displayId, threadId, surfaceId)
    }

    fun openWaylandClientChannel(
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): WaylandClientChannel {
        val displayId = waylandDisplayForThread(threadId)
            ?: return WaylandClientChannel.NoSession
        return waylandSessions.openClientChannel(displayId, threadId, timeoutMillis)
    }

    fun openWaylandWireProxy(
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): WaylandWireProxyResult {
        val displayId = waylandDisplayForThread(threadId)
            ?: return WaylandWireProxyResult.NoSession
        return waylandSessions.openWireProxy(displayId, threadId, timeoutMillis)
    }

    fun waylandDisplayForThread(threadId: AgentViewportThreadId): AgentDisplayId? =
        _state.value.displayIdForThread(threadId)

    fun openWaylandForTool(threadId: AgentViewportThreadId, title: String, timeoutMillis: Long) {
        openWayland(threadId, title)
        val displayId = checkNotNull(waylandDisplayForThread(threadId)) { "当前会话没有 Wayland 副屏" }
        // 已挂载的副屏可以保持最小化；尚无绑定时必须显示预览，才能创建资源。
        if (!waylandSessions.isBound(displayId, threadId) &&
            _state.value.workspaces[threadId]?.presentation?.layout == AgentViewportLayout.MINIMIZED
        ) {
            setLayout(threadId, AgentViewportLayout.WINDOWED)
        }
        check(waylandSessions.awaitBinding(displayId, threadId, timeoutMillis)) { "Wayland 副屏在初始化时被关闭" }
    }

    fun boundWaylandDisplayForThread(threadId: AgentViewportThreadId): AgentDisplayId? =
        waylandDisplayForThread(threadId)?.takeIf { waylandSessions.isBound(it, threadId) }

    fun openBoundWaylandWireProxy(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): WaylandWireProxyResult = waylandSessions.openBoundWireProxy(displayId, threadId, timeoutMillis)

    override fun replaceDisplayWindows(
        displayId: AgentDisplayId,
        windows: List<AgentDisplayWindowSnapshot>,
    ): Boolean {
        val snapshotsById = windows.associateBy(AgentDisplayWindowSnapshot::id)
        require(snapshotsById.size == windows.size) {
            "同一副屏的窗口快照不能包含重复窗口 ID"
        }
        var updated = false
        _state.update { state ->
            val display = state.waylandDisplays[displayId] ?: return@update state
            val newWindowIds = snapshotsById.keys - display.windows.keys
            val nextWindows = snapshotsById.mapValues { (windowId, snapshot) ->
                AgentDisplayWindow(
                    id = windowId,
                    owner = snapshot.owner,
                    process = AgentDisplayWindowProcess(
                        commandId = snapshot.processId,
                        platformPid = snapshot.platformPid,
                    ),
                    title = snapshot.title,
                )
            }
            val owners = nextWindows.values.map(AgentDisplayWindow::owner).toSet()
            val lastFocusedByOwner = owners.associateWith { owner ->
                display.lastFocusedByOwner[owner]
                    ?.takeIf(nextWindows::containsKey)
                    ?: nextWindows.values.last { it.owner == owner }.id
            }
            val visibleOwner = state.visibleOwnerForDisplay(displayId)
            val newVisibleWindowId = newWindowIds.lastOrNull { windowId ->
                nextWindows[windowId]?.owner == visibleOwner
            }
            val focusedWindowId = (display.focus as? AgentDisplayWindowFocus.Focused)
                ?.windowId
                ?.takeIf { windowId ->
                    val window = nextWindows[windowId]
                    window != null && (visibleOwner == null || window.owner == visibleOwner)
                }
            val selectedWindowId = newVisibleWindowId
                ?: focusedWindowId
                ?: visibleOwner?.let(lastFocusedByOwner::get)
            val focus = selectedWindowId?.let(AgentDisplayWindowFocus::Focused)
                ?: AgentDisplayWindowFocus.Empty
            val nextDisplay = display.copy(
                windows = nextWindows,
                focus = focus,
                lastFocusedByOwner = lastFocusedByOwner,
            )
            if (nextDisplay == display) return@update state
            updated = true
            state.copy(
                waylandDisplays = state.waylandDisplays + (
                    displayId to nextDisplay
                ),
            )
        }
        if (updated) activateVisibleWindow(displayId)
        return updated
    }

    fun bindDisplayWindowActivator(
        displayId: AgentDisplayId,
        activate: (AgentDisplayWindowFocus) -> Boolean,
    ): AutoCloseable = bindDisplayWindowActivator(
        displayId = displayId,
        activate = activate,
        activateAndWait = activate,
    )

    fun bindDisplayWindowActivator(
        displayId: AgentDisplayId,
        activate: (AgentDisplayWindowFocus) -> Boolean,
        activateAndWait: (AgentDisplayWindowFocus) -> Boolean,
    ): AutoCloseable {
        val binding = WindowActivatorBinding(
            activate = activate,
            activateAndWait = activateAndWait,
        )
        displayWindowActivators[displayId] = binding
        activateVisibleWindow(displayId)
        return AutoCloseable {
            displayWindowActivators.remove(displayId, binding)
        }
    }

    fun selectDisplayWindow(
        threadId: AgentViewportThreadId,
        windowId: AgentDisplayWindowId,
    ): Boolean = selectDisplayWindow(threadId, windowId, WindowActivation.BACKGROUND)

    private enum class WindowActivation { BACKGROUND, PRESENT }

    internal fun selectTask(threadId: AgentViewportThreadId, id: AgentViewportTaskId): Boolean =
        when (id) {
            is AgentViewportTaskId.Pane -> selectPane(threadId, id.kind)
            is AgentViewportTaskId.LinuxWindow -> selectDisplayWindow(threadId, id.windowId, WindowActivation.PRESENT)
            is AgentViewportTaskId.AndroidTask -> selectAndroidTask(threadId, id.taskId)
        }

    private fun selectAndroidTask(threadId: AgentViewportThreadId, taskId: com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId): Boolean {
        val state = _state.value
        if (state.activeThreadId != threadId) return false
        val pane = state.workspaces[threadId]?.panes?.get(AgentViewportPaneKind.ANDROID) as? AgentViewportPane.Android ?: return false
        if (pane.noticeFor(taskId) != null) {
            // 点离屏气泡只查看状态，不争抢系统焦点；跨屏只由「移回副屏」显式发起。
            val updated = _state.updateAndGet { current ->
                if (current.activeThreadId != threadId) return@updateAndGet current
                val workspace = current.workspaces[threadId] ?: return@updateAndGet current
                val android = current.androidPane(threadId) ?: return@updateAndGet current
                if (android.instanceId != pane.instanceId || android.noticeFor(taskId) == null) return@updateAndGet current
                current.copy(workspaces = current.workspaces +
                    (threadId to presentWorkspacePane(workspace, android.copy(selectedOffscreenTask = taskId))))
            }
            return (updated.visibleViewport?.pane as? AgentViewportPane.Android)?.selectedOffscreenTask == taskId
        }
        if (pane.tasks?.windows?.none { it.id == taskId } != false) return false
        val binding = androidTaskBindings[threadId] ?: return false
        val tasks = try { binding.focus(taskId) } catch (error: Exception) {
            android.util.Log.w("AgentViewport", "无法激活当前副屏的 Android 任务", error)
            return false
        } ?: return false
        if (tasks.focused != taskId || androidTaskBindings[threadId] !== binding) return false
        val updated = _state.updateAndGet { current ->
            if (current.activeThreadId != threadId || androidTaskBindings[threadId] !== binding) return@updateAndGet current
            val workspace = current.workspaces[threadId] ?: return@updateAndGet current
            val android = workspace.panes[AgentViewportPaneKind.ANDROID] as? AgentViewportPane.Android ?: return@updateAndGet current
            current.copy(workspaces = current.workspaces +
                (threadId to presentWorkspacePane(workspace, android.observeTasks(tasks).copy(selectedOffscreenTask = null))))
        }
        val visible = updated.visibleViewport
        return visible?.threadId == threadId && (visible.pane as? AgentViewportPane.Android)?.tasks?.focused == taskId
    }

    internal fun dismissClosedAndroidTask(threadId: AgentViewportThreadId, id: com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId) {
        _state.update { current ->
            val workspace = current.workspaces[threadId] ?: return@update current
            val pane = current.androidPane(threadId) ?: return@update current
            if (id !in pane.closedTasks) return@update current
            val next = pane.copy(
                closedTasks = pane.closedTasks - id,
                selectedOffscreenTask = pane.selectedOffscreenTask?.takeUnless { it == id },
                taskIcons = pane.taskIcons - id,
            )
            current.copy(workspaces = current.workspaces + (threadId to workspace.copy(panes = workspace.panes.update(next))))
        }
    }

    internal suspend fun closeWindow(threadId: AgentViewportThreadId, target: AgentViewportCloseTarget): Boolean {
        val visible = _state.value.visibleViewport ?: return false
        if (visible.threadId != threadId) return false
        return when (target) {
            is AgentViewportCloseTarget.Pane -> closePane(threadId, target.pane)
            is AgentViewportCloseTarget.ClosedAndroidTask -> {
                if (visible.closeTarget() != target) return false
                dismissClosedAndroidTask(threadId, target.taskId)
                true
            }
            is AgentViewportCloseTarget.AndroidTask -> {
                if (visible.closeTarget() != target) return false
                val binding = androidTaskBindings[threadId] ?: return false
                val snapshot = withContext(Dispatchers.IO) { binding.close(target.taskId) } ?: return false
                _state.update { state ->
                    val workspace = state.workspaces[threadId] ?: return@update state
                    val pane = state.androidPane(threadId) ?: return@update state
                    if (pane.instanceId != target.instanceId || androidTaskBindings[threadId] !== binding) return@update state
                    val observed = pane.observeTasks(snapshot)
                    val remaining = observed.copy(
                        selectedOffscreenTask = observed.selectedOffscreenTask?.takeUnless { it == target.taskId },
                        closedTasks = observed.closedTasks - target.taskId,
                        taskIcons = observed.taskIcons - target.taskId,
                    )
                    // 主动关闭不留「窗口已关闭」气泡，其他仍在运行或已离屏的任务都保留。
                    if (snapshot.windows.isEmpty() && remaining.closedTasks.isEmpty()) {
                        state.withoutPane(threadId, workspace, pane.kind)
                    } else state.copy(workspaces = state.workspaces + (threadId to workspace.copy(
                        panes = workspace.panes.update(remaining),
                    )))
                }
                true
            }
        }
    }

    private fun closePane(threadId: AgentViewportThreadId, expected: AgentViewportPane): Boolean {
        fun matches(visible: VisibleAgentViewport?): Boolean =
            visible != null && visible.threadId == threadId && samePane(visible.pane, expected) &&
                (expected !is AgentViewportPane.Android || (visible.pane as? AgentViewportPane.Android)?.instanceId == expected.instanceId) &&
                visible.closeTarget() is AgentViewportCloseTarget.Pane
        val before = _state.getAndUpdate { state ->
            if (!matches(state.visibleViewport)) return@getAndUpdate state
            state.withoutPane(threadId, state.workspaces.getValue(threadId), expected.kind)
        }
        val changed = matches(before.visibleViewport)
        if (changed && expected is AgentViewportPane.Wayland) waylandSessions.release(expected.displayId, threadId)
        if (changed && expected is AgentViewportPane.Vnc) releaseVnc(threadId)
        return changed
    }

    private fun AgentViewportState.withoutPane(
        threadId: AgentViewportThreadId, workspace: AgentViewportWorkspace, kind: AgentViewportPaneKind,
    ): AgentViewportState {
        val panes = workspace.panes.remove(kind)
        return copy(workspaces = if (panes == null) workspaces - threadId
            else workspaces + (threadId to workspace.copy(panes = panes)))
    }

    private fun selectPane(threadId: AgentViewportThreadId, kind: AgentViewportPaneKind): Boolean {
        val updated = _state.updateAndGet { state ->
            if (state.activeThreadId != threadId) return@updateAndGet state
            val workspace = state.workspaces[threadId] ?: return@updateAndGet state
            val pane = workspace.panes[kind] ?: return@updateAndGet state
            state.copy(workspaces = state.workspaces + (threadId to presentWorkspacePane(workspace, pane)))
        }
        val presented = updated.visibleViewport?.let { it.threadId == threadId && it.pane.kind == kind } == true
        if (presented && kind == AgentViewportPaneKind.WAYLAND) activateVisibleWindow()
        return presented
    }

    private fun selectDisplayWindow(
        threadId: AgentViewportThreadId,
        windowId: AgentDisplayWindowId,
        activation: WindowActivation,
    ): Boolean {
        val displayId = waylandDisplayForThread(threadId) ?: return false
        val owner = AgentDisplayWindowOwner.Thread(threadId)
        val currentState = _state.value
        if (currentState.activeThreadId != threadId) return false
        val currentDisplay = currentState.waylandDisplays[displayId] ?: return false
        val currentWindow = currentDisplay.windows[windowId] ?: return false
        if (currentWindow.owner != owner) return false
        val focus = AgentDisplayWindowFocus.Focused(windowId)
        val activator = displayWindowActivators[displayId] ?: return false
        if (!activator.activateAndWait(focus)) return false

        val updated = _state.updateAndGet { state ->
            if (state.activeThreadId != threadId || state.displayIdForThread(threadId) != displayId) {
                return@updateAndGet state
            }
            val display = state.waylandDisplays[displayId] ?: return@updateAndGet state
            if (display.windows[windowId]?.owner != owner) return@updateAndGet state
            val workspace = state.workspaces.getValue(threadId)
            val wayland = requireNotNull(workspace.panes[AgentViewportPaneKind.WAYLAND])
            state.copy(
                workspaces = when (activation) {
                    WindowActivation.BACKGROUND -> state.workspaces
                    WindowActivation.PRESENT -> state.workspaces + (threadId to presentWorkspacePane(workspace, wayland))
                },
                waylandDisplays = state.waylandDisplays + (
                    displayId to display.copy(
                        focus = focus,
                        lastFocusedByOwner = display.lastFocusedByOwner + (owner to windowId),
                    )
                ),
            )
        }
        val selected = updated.activeThreadId == threadId &&
            updated.displayIdForThread(threadId) == displayId &&
            updated.waylandDisplays[displayId]?.let { it.focus == focus && it.windows[windowId]?.owner == owner } == true
        // 窗口管理器已经收到旧请求；如果其等待期间发生切换，重新投影当前可见窗口。
        if (!selected) activateVisibleWindow(displayId)
        return selected
    }

    /** Returns only the windows owned by the requesting thread. */
    fun displayWindows(threadId: AgentViewportThreadId): List<AgentDisplayWindow> {
        val displayId = waylandDisplayForThread(threadId) ?: return emptyList()
        return _state.value.waylandDisplays[displayId]
            ?.windowsOwnedBy(threadId)
            .orEmpty()
    }

    fun focusedDisplayWindow(threadId: AgentViewportThreadId): AgentDisplayWindowId? {
        val displayId = waylandDisplayForThread(threadId) ?: return null
        return (_state.value.waylandDisplays[displayId]?.focus as? AgentDisplayWindowFocus.Focused)
            ?.windowId
    }

    suspend fun requestVnc(
        threadId: AgentViewportThreadId,
        target: AgentVncTarget,
        openTransport: suspend () -> AgentVncTransport,
        approvedByProfile: Boolean = false,
    ): AgentVncStatus = withContext(Dispatchers.Main.immediate) {
        conversationVncStatus(threadId, requestVncPane(threadId, target, openTransport, approvedByProfile))
    }

    internal fun requestVncPane(
        threadId: AgentViewportThreadId,
        target: AgentVncTarget,
        openTransport: suspend () -> AgentVncTransport,
        approvedByProfile: Boolean = false,
    ): VncRequest {
        check(_state.value.activeThreadId == threadId) { "请先切到发起请求的 Agent 会话" }
        val owner = VncOwner.Conversation(threadId)
        val existing = vncRequests.value[owner]
        if (existing != null) {
            check(existing.control.matches(target)) { "切换 VNC 主机前，请先断开当前连接" }
            return existing
        }
        return takeProfileVnc(owner, target) ?: createVncRequest(owner, target, openTransport, approvedByProfile)
    }

    /** Start the profile's desktop even when the user is in Settings without a conversation. */
    suspend fun requestProfileVnc(target: AgentVncTarget, openTransport: suspend () -> AgentVncTransport) {
        withContext(Dispatchers.Main.immediate) { openProfileVnc(target, openTransport) }
    }

    internal fun openProfileVnc(target: AgentVncTarget, openTransport: suspend () -> AgentVncTransport) {
        val current = _state.value.activeThreadId?.let { vncRequests.value[VncOwner.Conversation(it)] }
        val standalone = vncRequests.value[VncOwner.Application]
        if (current?.control?.matches(target) == true || standalone?.control?.matches(target) == true) return
        closeProfileVnc()
        createVncRequest(VncOwner.Application, target, openTransport, approvedByProfile = true)
    }

    suspend fun adoptProfileVnc(threadId: AgentViewportThreadId, target: AgentVncTarget) {
        withContext(Dispatchers.Main.immediate) {
            val owner = VncOwner.Conversation(threadId)
            if (_state.value.activeThreadId == threadId && owner !in vncRequests.value) {
                takeProfileVnc(owner, target)
            }
        }
    }

    internal fun closeProfileVnc() {
        vncRequests.getAndUpdate { it - VncOwner.Application }[VncOwner.Application]?.control?.dispose()
    }

    private fun takeProfileVnc(owner: VncOwner.Conversation, target: AgentVncTarget): VncRequest? {
        val request = vncRequests.value[VncOwner.Application]?.takeIf { it.control.matches(target) } ?: return null
        vncRequests.update { (it - VncOwner.Application) + (owner to request) }
        if (request.control.isLive) presentVncPane(owner.threadId, request.pane)
        return request
    }

    private fun createVncRequest(
        owner: VncOwner,
        target: AgentVncTarget,
        openTransport: suspend () -> AgentVncTransport,
        approvedByProfile: Boolean,
    ): VncRequest {
        val factory = checkNotNull(vncDisplayPaneFactory) { "当前构建未启用 VNC" }
        val pane = AgentViewportPane.Vnc(target)
        val request = VncRequest(pane, factory.create(
            target, openTransport, approvedByProfile,
            onConnected = {
                val scope = vncOwner(pane)
                if (scope is VncOwner.Conversation) presentVncPane(scope.threadId, pane)
            },
            onConnectionLost = {
                val scope = vncOwner(pane)
                if (scope is VncOwner.Conversation) hideVncPane(scope.threadId)
            },
            onDisconnected = {
                when (val scope = vncOwner(pane)) {
                    VncOwner.Application -> closeProfileVnc()
                    is VncOwner.Conversation -> removeVncRequest(scope.threadId)
                    null -> Unit
                }
            },
        ))
        vncRequests.update { it + (owner to request) }
        return request
    }

    private fun vncOwner(pane: AgentViewportPane.Vnc): VncOwner? =
        vncRequests.value.entries.firstOrNull { it.value.pane == pane }?.key

    internal fun presentVncPane(threadId: AgentViewportThreadId, pane: AgentViewportPane.Vnc) {
        check(vncRequests.value[VncOwner.Conversation(threadId)]?.pane == pane) { "VNC 请求已取消" }
        _state.update { state ->
            val workspace = state.workspaces[threadId]
            val next = openWorkspacePane(workspace, pane)
                .copy(presentation = AgentViewportPresentation(AgentPanelState.ICON))
            state.copy(workspaces = state.workspaces + (threadId to next))
        }
    }

    internal fun vncPane(threadId: AgentViewportThreadId, descriptor: AgentViewportPane.Vnc): VncDisplayPane? =
        vncRequests.value[VncOwner.Conversation(threadId)]?.takeIf { it.pane == descriptor }?.control

    suspend fun vncStatus(threadId: AgentViewportThreadId): AgentVncStatus =
        withContext(Dispatchers.Main.immediate) {
            check(_state.value.activeThreadId == threadId) { "请先切到发起请求的 Agent 会话" }
            val request = vncRequests.value[VncOwner.Conversation(threadId)] ?: return@withContext AgentVncStatus.NotRequested
            conversationVncStatus(threadId, request)
        }

    private fun conversationVncStatus(threadId: AgentViewportThreadId, request: VncRequest): AgentVncStatus {
        val status = request.control.status()
        // 接管已有桌面时，等会话副屏挂载后再允许 Agent 截图。
        return if (status is AgentVncStatus.Connected && vncBindings[threadId]?.instanceId != request.pane.instanceId)
            AgentVncStatus.Connecting
        else status
    }

    suspend fun captureVnc(threadId: AgentViewportThreadId): AgentVncSnapshot =
        withContext(Dispatchers.Main.immediate) { requireVncBinding(threadId).control.capture() }

    suspend fun sendVncInput(threadId: AgentViewportThreadId, input: AgentVncInput) {
        withContext(Dispatchers.Main.immediate) {
            val binding = requireVncBinding(threadId)
            binding.control.input(input) {
                check(requireVncBinding(threadId) === binding) { "VNC 副屏已切换，请重新截图" }
            }
        }
    }

    suspend fun closeVnc(threadId: AgentViewportThreadId) =
        withContext(Dispatchers.Main.immediate) {
            check(_state.value.activeThreadId == threadId) { "请先切到发起请求的 Agent 会话" }
            removeVncRequest(threadId)
        }

    private fun removeVncRequest(threadId: AgentViewportThreadId) {
        hideVncPane(threadId)
        releaseVnc(threadId)
    }

    private fun hideVncPane(threadId: AgentViewportThreadId) {
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            if (workspace.panes[AgentViewportPaneKind.VNC] == null) return@update state
            state.withoutPane(threadId, workspace, AgentViewportPaneKind.VNC)
        }
    }

    private fun releaseVnc(threadId: AgentViewportThreadId) {
        val owner = VncOwner.Conversation(threadId)
        val removed = vncRequests.getAndUpdate { it - owner }[owner]
        vncBindings.remove(threadId)
        removed?.control?.dispose()
    }

    internal fun bindVnc(
        threadId: AgentViewportThreadId,
        pane: AgentViewportPane.Vnc,
        control: VncDisplayPane,
    ): AutoCloseable {
        val binding = VncBinding(pane.instanceId, control)
        val current = _state.value.workspaces[threadId]?.panes?.get(AgentViewportPaneKind.VNC) as? AgentViewportPane.Vnc
        if (current?.instanceId == pane.instanceId) vncBindings[threadId] = binding
        return AutoCloseable { vncBindings.remove(threadId, binding) }
    }

    private fun requireVncBinding(threadId: AgentViewportThreadId): VncBinding {
        val state = _state.value
        val visible = state.visibleViewport
        check(visible?.threadId == threadId && visible.layout != AgentViewportLayout.MINIMIZED) {
            "VNC 工具只能操作此会话前台的远程桌面"
        }
        val pane = checkNotNull(visible.pane as? AgentViewportPane.Vnc) {
            "VNC 工具只能操作此会话前台的远程桌面"
        }
        return checkNotNull(vncBindings[threadId]?.takeIf { it.instanceId == pane.instanceId }) {
            "VNC 副屏尚未就绪"
        }
    }

    fun openDebugBrowser(
        threadId: AgentViewportThreadId,
        url: String,
        title: String = "副屏调试",
    ) {
        require(url.isNotBlank()) { "url 不能为空" }
        showWorkspace(
            threadId = threadId,
            pane = AgentViewportPane.DebugBrowser(
                url = url,
                title = title,
                browserState = initialBrowserState(url),
            ),
        )
    }

    fun selectThread(threadId: AgentViewportThreadId?) {
        _state.update { state ->
            state.copy(activeThreadId = threadId).focusWindowFor(threadId)
        }
        activateVisibleWindow()
    }

    fun setPanel(threadId: AgentViewportThreadId, panel: AgentPanelState): Boolean {
        if (threadId !in _state.value.workspaces) return false
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            state.copy(
                workspaces = state.workspaces + (
                    threadId to workspace.copy(
                        presentation = workspace.presentation.copy(panel = panel),
                    )
                ),
            )
        }
        return true
    }

    fun setInputPolicy(threadId: AgentViewportThreadId, policy: AgentInputPolicy): Boolean {
        if (threadId !in _state.value.workspaces) return false
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            state.copy(
                workspaces = state.workspaces + (
                    threadId to workspace.copy(inputPolicy = policy)
                ),
            )
        }
        return true
    }

    fun setLayout(
        threadId: AgentViewportThreadId,
        layout: AgentViewportLayout,
        panel: AgentPanelState? = null,
    ): Boolean {
        val state = _state.value
        if (state.visibleViewport?.threadId != threadId) return false
        _state.update { current ->
            if (current.activeThreadId != threadId) return@update current
            val workspace = current.workspaces[threadId] ?: return@update current
            val presentation = workspace.presentation
            current.copy(workspaces = current.workspaces + (
                threadId to workspace.copy(presentation = presentation.copy(layout = layout, panel = panel ?: presentation.panel))
            ))
        }
        return true
    }

    fun updateBrowserState(threadId: AgentViewportThreadId, source: AgentViewportPane, browserState: AgentBrowserState): Boolean {
        if (threadId !in _state.value.workspaces) return false
        var updated = false
        _state.update { state ->
            val workspace = state.workspaces[threadId] ?: return@update state
            val currentPane = workspace.panes[source.kind] ?: return@update state
            if (!samePane(currentPane, source)) return@update state
            val pane = when (currentPane) {
                is AgentViewportPane.Browser -> {
                    if (currentPane.browserState == browserState) return@update state
                    currentPane.copy(browserState = browserState)
                }
                is AgentViewportPane.DebugBrowser -> {
                    if (currentPane.browserState == browserState) return@update state
                    currentPane.copy(browserState = browserState)
                }
                is AgentViewportPane.Wayland,
                is AgentViewportPane.Vnc,
                is AgentViewportPane.Android -> return@update state
            }
            updated = true
            state.copy(
                workspaces = state.workspaces + (threadId to workspace.copy(panes = workspace.panes.update(pane))),
            )
        }
        return updated
    }

    fun bindBrowserControl(
        threadId: AgentViewportThreadId,
        source: AgentViewportPane,
        execute: (WebViewPaneCommand) -> Boolean,
    ): AutoCloseable {
        require(source is AgentViewportPane.Browser || source is AgentViewportPane.DebugBrowser)
        val target = threadId to source.kind
        val binding = BrowserControlBinding(source, execute)
        browserControls[target] = binding
        return AutoCloseable {
            browserControls.remove(target, binding)
        }
    }

    fun bindPaneSnapshot(
        threadId: AgentViewportThreadId,
        capture: (callback: (Bitmap?) -> Unit) -> Unit,
    ): AutoCloseable {
        val binding = PaneSnapshotCapture(capture)
        paneSnapshotCaptures[threadId] = binding
        return AutoCloseable {
            paneSnapshotCaptures.remove(threadId, binding)
        }
    }

    fun capturePaneSnapshot(
        threadId: AgentViewportThreadId,
        callback: (Bitmap?) -> Unit,
    ): Boolean {
        if (threadId !in _state.value.workspaces) return false
        val capture = paneSnapshotCaptures[threadId] ?: return false
        capture.capture(callback)
        return true
    }

    fun captureAndroidPaneSnapshot(threadId: AgentViewportThreadId, callback: (Bitmap?) -> Unit): Boolean {
        val instanceId = _state.value.androidPane(threadId)?.instanceId ?: return false
        val binding = androidDisplayBindings.value[threadId] ?: return false
        if (binding.instanceId != instanceId) return false
        binding.capture(callback)
        return true
    }

    fun executeBrowserCommand(
        threadId: AgentViewportThreadId,
        command: WebViewPaneCommand,
    ): Boolean {
        val workspace = _state.value.workspaces[threadId] ?: return false
        val kind = if (workspace.pane is AgentViewportPane.DebugBrowser) {
            AgentViewportPaneKind.DEBUG_BROWSER
        } else AgentViewportPaneKind.BROWSER
        val pane = workspace.panes[kind] ?: return false
        val binding = browserControls[threadId to kind] ?: return false
        return samePane(binding.source, pane) && binding.execute(command)
    }

    fun removeThread(threadId: AgentViewportThreadId): Boolean {
        if (threadId !in _state.value.workspaces && VncOwner.Conversation(threadId) !in vncRequests.value) return false
        releaseVnc(threadId)
        browserControls.keys.removeIf { it.first == threadId }
        androidDisplayBindings.update { it - threadId }
        paneSnapshotCaptures.remove(threadId)
        val displayId = waylandDisplayForThread(threadId)
        if (displayId != null) waylandSessions.release(displayId, threadId)
        _state.update { state ->
            state.copy(
                activeThreadId = state.activeThreadId.takeUnless { it == threadId },
                workspaces = state.workspaces - threadId,
            )
        }
        return true
    }

    fun handleBack(): Boolean {
        val viewport = _state.value.visibleViewport ?: return false
        if (viewport.layout != AgentViewportLayout.FULLSCREEN) return false
        return when (viewport.panel) {
            AgentPanelState.CURRENT_TURN -> setPanel(
                viewport.threadId,
                AgentPanelState.COMPOSER,
            )
            AgentPanelState.COMPOSER -> setPanel(
                viewport.threadId,
                AgentPanelState.ICON,
            )
            AgentPanelState.ICON -> setLayout(viewport.threadId, AgentViewportLayout.WINDOWED)
        }
    }

    private fun showWorkspace(
        threadId: AgentViewportThreadId,
        pane: AgentViewportPane,
        keepExistingInBackground: Boolean = false,
    ) {
        _state.update { state ->
            val existing = state.workspaces[threadId]
            val currentPane = existing?.panes?.get(pane.kind)
            // 重复打开仍有效的副屏只更新标题。旧实例被移除后，显式打开才换新身份。
            val nextPane = if (pane is AgentViewportPane.Android && currentPane is AgentViewportPane.Android)
                currentPane.copy(title = pane.title) else pane
            if (keepExistingInBackground && existing?.panes?.get(pane.kind) != null) {
                return@update state.copy(workspaces = state.workspaces + (
                    threadId to existing.copy(panes = existing.panes.update(nextPane))
                ))
            }
            state.copy(
                activeThreadId = threadId,
                workspaces = state.workspaces + (threadId to openWorkspacePane(existing, nextPane)),
            )
        }
    }

    private fun presentWorkspacePane(existing: AgentViewportWorkspace, pane: AgentViewportPane): AgentViewportWorkspace =
        existing.copy(panes = existing.panes.present(pane))

    private fun openWorkspacePane(existing: AgentViewportWorkspace?, pane: AgentViewportPane): AgentViewportWorkspace {
        val panel = when (pane) {
            is AgentViewportPane.Browser, is AgentViewportPane.DebugBrowser, is AgentViewportPane.Vnc -> AgentPanelState.ICON
            is AgentViewportPane.Android, is AgentViewportPane.Wayland -> AgentPanelState.COMPOSER
        }
        if (existing == null) return AgentViewportWorkspace(pane, AgentViewportPresentation(panel))
        val presented = presentWorkspacePane(existing, pane)
        return if (existing.panes[pane.kind] != null) presented
        else presented.copy(presentation = presented.presentation.copy(panel = panel))
    }

    private fun samePane(previous: AgentViewportPane?, next: AgentViewportPane): Boolean = when (next) {
        is AgentViewportPane.Android -> previous is AgentViewportPane.Android
        is AgentViewportPane.Browser -> previous is AgentViewportPane.Browser && previous.sessionId == next.sessionId
        is AgentViewportPane.DebugBrowser -> previous is AgentViewportPane.DebugBrowser
        is AgentViewportPane.Vnc -> previous is AgentViewportPane.Vnc && previous.instanceId == next.instanceId
        is AgentViewportPane.Wayland -> previous is AgentViewportPane.Wayland && previous.displayId == next.displayId
    }

    private fun showBrowser(
        threadId: AgentViewportThreadId,
        sessionId: BrowserSessionId,
        initialContent: AgentBrowserInitialContent,
        title: String,
    ) {
        val initialState = when (initialContent) {
            AgentBrowserInitialContent.Empty -> AgentBrowserState(
                url = EMPTY_BROWSER_URL,
                canGoBack = false,
                canGoForward = false,
                loadingState = AgentBrowserLoadingState.IDLE,
            )
            is AgentBrowserInitialContent.Url -> initialBrowserState(initialContent.value)
        }
        showWorkspace(
            threadId = threadId,
            pane = AgentViewportPane.Browser(
                sessionId = sessionId,
                initialContent = initialContent,
                title = title,
                browserState = initialState,
            ),
        )
    }

    private fun AgentViewportState.focusWindowFor(
        threadId: AgentViewportThreadId?,
    ): AgentViewportState {
        val owner = threadId?.let(AgentDisplayWindowOwner::Thread) ?: return this
        val displayId = displayIdForThread(threadId) ?: return this
        val display = waylandDisplays[displayId] ?: return this
        val selectedWindowId = display.lastFocusedByOwner[owner]
            ?.takeIf(display.windows::containsKey)
            ?: display.windows.values.lastOrNull { it.owner == owner }?.id
        val nextDisplay = display.copy(
            focus = selectedWindowId?.let(AgentDisplayWindowFocus::Focused)
                ?: AgentDisplayWindowFocus.Empty,
            lastFocusedByOwner = if (selectedWindowId == null) {
                display.lastFocusedByOwner - owner
            } else {
                display.lastFocusedByOwner + (owner to selectedWindowId)
            },
        )
        return copy(waylandDisplays = waylandDisplays + (displayId to nextDisplay))
    }

    private fun AgentViewportState.isViewing(
        displayId: AgentDisplayId,
        owner: AgentDisplayWindowOwner,
    ): Boolean {
        val threadOwner = owner as? AgentDisplayWindowOwner.Thread ?: return false
        return activeThreadId == threadOwner.threadId &&
            displayIdForThread(threadOwner.threadId) == displayId
    }

    private fun AgentViewportState.visibleOwnerForDisplay(
        displayId: AgentDisplayId,
    ): AgentDisplayWindowOwner.Thread? {
        val threadId = activeThreadId ?: return null
        return AgentDisplayWindowOwner.Thread(threadId)
            .takeIf { displayIdForThread(threadId) == displayId }
    }

    private fun AgentViewportState.displayIdForThread(
        threadId: AgentViewportThreadId,
    ): AgentDisplayId? =
        (workspaces[threadId]?.panes?.get(AgentViewportPaneKind.WAYLAND) as? AgentViewportPane.Wayland)?.displayId

    private fun AgentDisplayWindowFocus.references(
        windows: Map<AgentDisplayWindowId, AgentDisplayWindow>,
    ): Boolean = when (this) {
        AgentDisplayWindowFocus.Empty -> true
        is AgentDisplayWindowFocus.Focused -> windowId in windows
    }

    private fun activateVisibleWindow(displayId: AgentDisplayId? = null): Boolean {
        val state = _state.value
        val activeThreadId = state.activeThreadId ?: return false
        val activeDisplayId = waylandDisplayForThread(activeThreadId) ?: return false
        if (displayId != null && displayId != activeDisplayId) return false
        val display = state.waylandDisplays[activeDisplayId] ?: return false
        return displayWindowActivators[activeDisplayId]?.activate?.invoke(display.focus) == true
    }

    override fun onCleared() {
        browserControls.clear()
        paneSnapshotCaptures.clear()
        displayWindowActivators.clear()
        waylandSessions.clear()
        androidDisplayBindings.value = emptyMap()
        super.onCleared()
    }

    private fun initialBrowserState(url: String): AgentBrowserState {
        return AgentBrowserState(
            url = url,
            canGoBack = false,
            canGoForward = false,
            loadingState = AgentBrowserLoadingState.LOADING,
        )
    }

    private data class BrowserControlBinding(
        val source: AgentViewportPane,
        val execute: (WebViewPaneCommand) -> Boolean,
    )

    private data class PaneSnapshotCapture(
        val capture: (callback: (Bitmap?) -> Unit) -> Unit,
    )

    private data class WindowActivatorBinding(
        val activate: (AgentDisplayWindowFocus) -> Boolean,
        val activateAndWait: (AgentDisplayWindowFocus) -> Boolean,
    )
}

private const val EMPTY_BROWSER_URL = "about:blank"
