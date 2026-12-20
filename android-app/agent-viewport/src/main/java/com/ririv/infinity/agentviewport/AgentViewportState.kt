package com.ririv.infinity.agentviewport

import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.guibridge.WaylandSessionId

@JvmInline
value class AgentViewportThreadId(val value: String) {
    init {
        require(value.isNotBlank()) { "threadId 不能为空" }
    }
}

/** 标识应用共享的 Wayland 副屏，独立于使用它的 Agent 会话。 */
enum class AgentDisplayId(val stableValue: String) {
    Default("default"),
}

/** Records who owns a window without using nullable thread ids. */
sealed interface AgentDisplayWindowOwner {
    data class Thread(val threadId: AgentViewportThreadId) : AgentDisplayWindowOwner

    data object User : AgentDisplayWindowOwner

    data object System : AgentDisplayWindowOwner
}

/** Identifies a native window inside one logical display. */
sealed interface AgentDisplayWindowId {
    data class Wayland(val value: Long) : AgentDisplayWindowId {
        init {
            require(value > 0) { "Wayland 窗口 ID 必须大于 0" }
        }
    }

    data class X11(val value: Long) : AgentDisplayWindowId {
        init {
            require(value > 0) { "X11 窗口 ID 必须大于 0" }
        }
    }
}

@JvmInline
value class AgentDisplayProcessId(val value: String) {
    init {
        require(value.isNotBlank()) { "命令进程 ID 不能为空" }
    }
}

data class AgentDisplayWindowProcess(
    val commandId: AgentDisplayProcessId,
    val platformPid: Int,
) {
    init {
        require(platformPid > 0) { "平台进程 PID 必须大于 0" }
    }
}

data class AgentDisplayWindow(
    val id: AgentDisplayWindowId,
    val owner: AgentDisplayWindowOwner,
    val process: AgentDisplayWindowProcess,
    val title: String,
)

/** Expresses whether a logical display currently presents one concrete window. */
sealed interface AgentDisplayWindowFocus {
    data object Empty : AgentDisplayWindowFocus

    data class Focused(
        val windowId: AgentDisplayWindowId,
    ) : AgentDisplayWindowFocus
}

data class AgentWaylandDisplay(
    val id: AgentDisplayId,
    val title: String,
    val windows: Map<AgentDisplayWindowId, AgentDisplayWindow> = emptyMap(),
    val focus: AgentDisplayWindowFocus = AgentDisplayWindowFocus.Empty,
    val lastFocusedByOwner: Map<AgentDisplayWindowOwner, AgentDisplayWindowId> = emptyMap(),
)

/** Agent 对话面板在副屏上方的三个稳定状态。 */
enum class AgentPanelState {
    ICON,
    COMPOSER,
    CURRENT_TURN,
}

enum class AgentBrowserLoadingState {
    IDLE,
    LOADING,
    DISCONNECTED,
}

enum class AgentWaylandClipboardSharing {
    ENABLED,
    DISABLED,
}

data class AgentBrowserState(
    val url: String,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val loadingState: AgentBrowserLoadingState,
    val siteIcon: android.graphics.Bitmap? = null,
)

sealed interface AgentBrowserInitialContent {
    data object Empty : AgentBrowserInitialContent

    data class Url(val value: String) : AgentBrowserInitialContent {
        init {
            require(value.isNotBlank()) { "初始 URL 不能为空" }
        }
    }
}

sealed interface AgentViewportPane {
    data class Android(
        val title: String,
        internal val instanceId: java.util.UUID = java.util.UUID.randomUUID(),
        val tasks: com.ririv.infinity.virtualdisplay.AndroidDisplayTasks? = null,
        internal val taskIcons: Map<com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId, android.graphics.Bitmap> = emptyMap(),
        internal val selectedOffscreenTask: com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId? = null,
        internal val closedTasks: Map<com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId, com.ririv.infinity.virtualdisplay.AndroidDisplayTask> = emptyMap(),
    ) : AgentViewportPane

    data class Browser(
        val sessionId: BrowserSessionId,
        val initialContent: AgentBrowserInitialContent,
        val title: String,
        val browserState: AgentBrowserState,
    ) : AgentViewportPane

    data class DebugBrowser(
        val url: String,
        val title: String,
        val browserState: AgentBrowserState,
    ) : AgentViewportPane

    data class Vnc(
        val target: AgentVncTarget,
        internal val instanceId: java.util.UUID = java.util.UUID.randomUUID(),
    ) : AgentViewportPane

    data class Wayland(
        val displayId: AgentDisplayId,
        val title: String,
        val clipboardSharing: AgentWaylandClipboardSharing = AgentWaylandClipboardSharing.ENABLED,
    ) : AgentViewportPane
}

data class AgentViewportPresentation(
    val panel: AgentPanelState,
    val layout: AgentViewportLayout = AgentViewportLayout.FULLSCREEN,
)

enum class AgentViewportLayout {
    FULLSCREEN,
    WINDOWED,
    MINIMIZED;

    internal val isMinimized get() = this == MINIMIZED
}

data class AgentViewportWorkspace(
    val panes: AgentViewportPanes,
    val presentation: AgentViewportPresentation,
    val inputPolicy: AgentInputPolicy = AgentInputPolicy.CaptureAll,
) {
    constructor(
        pane: AgentViewportPane,
        presentation: AgentViewportPresentation,
        inputPolicy: AgentInputPolicy = AgentInputPolicy.CaptureAll,
    ) : this(AgentViewportPanes(pane), presentation, inputPolicy)

    val pane: AgentViewportPane get() = panes.foreground
    val androidWindowInstanceId get() = (panes[AgentViewportPaneKind.ANDROID] as? AgentViewportPane.Android)?.instanceId
}

data class VisibleAgentViewport(
    val threadId: AgentViewportThreadId,
    val pane: AgentViewportPane,
    val panel: AgentPanelState,
    val layout: AgentViewportLayout,
    val inputPolicy: AgentInputPolicy,
)

data class AgentViewportState(
    val activeThreadId: AgentViewportThreadId? = null,
    val workspaces: Map<AgentViewportThreadId, AgentViewportWorkspace> = emptyMap(),
    val waylandDisplays: Map<AgentDisplayId, AgentWaylandDisplay> = emptyMap(),
) {
    val visibleViewport: VisibleAgentViewport?
        get() {
            val threadId = activeThreadId ?: return null
            val workspace = workspaces[threadId] ?: return null
            val presentation = workspace.presentation
            return VisibleAgentViewport(
                threadId = threadId,
                pane = workspace.pane,
                panel = presentation.panel,
                layout = presentation.layout,
                inputPolicy = workspace.inputPolicy,
            )
        }
}

internal fun AgentDisplayId.toWaylandSessionId(): WaylandSessionId =
    WaylandSessionId("display-$stableValue")

sealed interface AgentWebPresentation {
    data object Full : AgentWebPresentation
    data class Minimized(
        val threadId: AgentViewportThreadId,
        val task: AgentWebTask,
        val rearTaskType: AgentWebTaskType?,
    ) : AgentWebPresentation
    data class Windowed(
        val threadId: AgentViewportThreadId,
        val panel: AgentPanelState,
        val surface: AgentWebSurface,
    ) : AgentWebPresentation

    data class Workspace(
        val threadId: AgentViewportThreadId,
        val panel: AgentPanelState,
        val surface: AgentWebSurface,
    ) : AgentWebPresentation
}

enum class AgentWebTaskType { BROWSER, WAYLAND, ANDROID, VNC }

data class AgentWebTask(val type: AgentWebTaskType, val title: String)

private val AgentViewportPaneKind.webTaskType: AgentWebTaskType
    get() = when (this) {
        AgentViewportPaneKind.ANDROID -> AgentWebTaskType.ANDROID
        AgentViewportPaneKind.BROWSER, AgentViewportPaneKind.DEBUG_BROWSER -> AgentWebTaskType.BROWSER
        AgentViewportPaneKind.WAYLAND -> AgentWebTaskType.WAYLAND
        AgentViewportPaneKind.VNC -> AgentWebTaskType.VNC
    }

sealed interface AgentWebSurface {
    data class Android(val title: String) : AgentWebSurface
    data class Vnc(val title: String) : AgentWebSurface

    data class Browser(
        val title: String,
        val state: AgentBrowserState,
    ) : AgentWebSurface

    data class Wayland(
        val title: String,
    ) : AgentWebSurface
}

val AgentViewportState.webPresentation: AgentWebPresentation
    get() {
        val viewport = visibleViewport ?: return AgentWebPresentation.Full
        if (viewport.layout == AgentViewportLayout.MINIMIZED) {
            val tasks = requireNotNull(visibleWindowTasks())
            val focused = tasks.windows.firstOrNull { it.id == tasks.focused }
            return AgentWebPresentation.Minimized(
                viewport.threadId,
                AgentWebTask(viewport.pane.kind.webTaskType, focused?.title?.takeIf(String::isNotBlank) ?: viewport.pane.title),
                tasks.windows.firstOrNull { it.id != tasks.focused }?.kind?.webTaskType,
            )
        }
        val surface = when (val pane = viewport.pane) {
                is AgentViewportPane.Android -> AgentWebSurface.Android(
                    pane.tasks?.windows?.firstOrNull { it.id == pane.tasks.focused }?.label ?: pane.title,
                )
                is AgentViewportPane.Browser -> AgentWebSurface.Browser(
                    title = pane.title,
                    state = pane.browserState,
                )
                is AgentViewportPane.DebugBrowser -> AgentWebSurface.Browser(
                    title = pane.title,
                    state = pane.browserState,
                )
                is AgentViewportPane.Wayland -> AgentWebSurface.Wayland(title = pane.title)
                is AgentViewportPane.Vnc -> AgentWebSurface.Vnc(title = pane.target.host)
        }
        return when (viewport.layout) {
            AgentViewportLayout.FULLSCREEN -> AgentWebPresentation.Workspace(viewport.threadId, viewport.panel, surface)
            AgentViewportLayout.WINDOWED -> AgentWebPresentation.Windowed(viewport.threadId, viewport.panel, surface)
            AgentViewportLayout.MINIMIZED -> error("收起布局必须使用标题栏呈现")
        }
    }
