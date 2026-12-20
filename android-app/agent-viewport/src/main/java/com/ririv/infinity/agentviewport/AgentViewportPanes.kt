package com.ririv.infinity.agentviewport

/** 每类副屏只有一个槽位；同一会话可保留不同类型，前景一定是其中之一。 */
internal enum class AgentViewportPaneKind { ANDROID, BROWSER, DEBUG_BROWSER, WAYLAND, VNC }

internal val AgentViewportPane.kind: AgentViewportPaneKind
    get() = when (this) {
        is AgentViewportPane.Android -> AgentViewportPaneKind.ANDROID
        is AgentViewportPane.Browser -> AgentViewportPaneKind.BROWSER
        is AgentViewportPane.DebugBrowser -> AgentViewportPaneKind.DEBUG_BROWSER
        is AgentViewportPane.Wayland -> AgentViewportPaneKind.WAYLAND
        is AgentViewportPane.Vnc -> AgentViewportPaneKind.VNC
    }

data class AgentViewportPanes private constructor(
    val foreground: AgentViewportPane,
    private val background: Map<AgentViewportPaneKind, AgentViewportPane>,
) {
    constructor(pane: AgentViewportPane) : this(pane, emptyMap())

    val all: List<AgentViewportPane> get() = listOf(foreground) + background.values

    internal operator fun get(kind: AgentViewportPaneKind): AgentViewportPane? =
        if (foreground.kind == kind) foreground else background[kind]

    internal fun present(pane: AgentViewportPane): AgentViewportPanes {
        if (pane.kind == foreground.kind) return copy(foreground = pane)
        return AgentViewportPanes(pane, (background - pane.kind) + (foreground.kind to foreground))
    }

    internal fun update(pane: AgentViewportPane): AgentViewportPanes {
        require(this[pane.kind] != null) { "不能更新未打开的副屏" }
        return if (pane.kind == foreground.kind) copy(foreground = pane)
        else copy(background = background + (pane.kind to pane))
    }

    internal fun remove(kind: AgentViewportPaneKind): AgentViewportPanes? {
        if (foreground.kind != kind) return copy(background = background - kind)
        val next = background.values.lastOrNull() ?: return null
        return AgentViewportPanes(next, background - next.kind)
    }
}
