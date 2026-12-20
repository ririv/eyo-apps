package com.ririv.infinity.agentviewport

import androidx.compose.runtime.Composable
import com.ririv.infinity.displaypane.RetainedDisplayPane

internal interface VncDisplayPane : RetainedDisplayPane {
    val isLive: Boolean
    fun matches(requested: AgentVncTarget): Boolean
    fun status(): AgentVncStatus
    fun capture(): AgentVncSnapshot
    suspend fun input(command: AgentVncInput, requireScope: () -> Unit)

    @Composable
    fun ProfileDesktop(onDismiss: () -> Unit)

    @Composable
    fun ConnectionCard(onDismiss: () -> Unit)
}

internal fun interface VncDisplayPaneFactory {
    fun create(
        target: AgentVncTarget,
        openTransport: suspend () -> AgentVncTransport,
        approvedByProfile: Boolean,
        onConnected: () -> Unit,
        onConnectionLost: () -> Unit,
        onDisconnected: () -> Unit,
    ): VncDisplayPane
}
