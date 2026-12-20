package com.ririv.infinity.agentviewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/** Hosts approval on the main application surface and displays desktops opened from Settings. */
@Composable
fun AgentVncConnectionCard(viewModel: AgentViewportViewModel) {
    val state by viewModel.state.collectAsState()
    val requests by viewModel.vncRequests.collectAsState()
    val profile = requests[AgentViewportViewModel.VncOwner.Application]
    if (profile != null) {
        key(profile.pane.instanceId) {
            profile.control.ConnectionCard(onDismiss = viewModel::closeProfileVnc)
            profile.control.ProfileDesktop(onDismiss = viewModel::closeProfileVnc)
        }
        return
    }
    val thread = state.activeThreadId ?: return
    val request = requests[AgentViewportViewModel.VncOwner.Conversation(thread)] ?: return
    val scope = rememberCoroutineScope()
    key(request.pane.instanceId) {
        request.control.ConnectionCard(onDismiss = { scope.launch { viewModel.closeVnc(thread) } })
    }
}
