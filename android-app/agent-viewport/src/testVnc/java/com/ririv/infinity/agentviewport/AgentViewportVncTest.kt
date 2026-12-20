package com.ririv.infinity.agentviewport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentViewportVncTest {
    @Test
    fun profileVncStartsWithoutAConversationAndItsRequestMovesIntoTheAgentWorkspace() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("agent")
        val route = AgentVncRoute.Ssh("ssh:host")
        val target = AgentVncTarget("127.0.0.1", 5900, AgentVncAuthentication.AUTO, route)
        val transport = suspend { error("不应在请求阶段打开通道") }

        viewModel.openProfileVnc(target, transport)
        val original = viewModel.vncRequests.value.getValue(AgentViewportViewModel.VncOwner.Application)
        assertEquals(null, viewModel.state.value.activeThreadId)

        viewModel.selectThread(thread)
        assertEquals(original, viewModel.requestVncPane(thread, target, transport))
        assertFalse(AgentViewportViewModel.VncOwner.Application in viewModel.vncRequests.value)
        assertEquals(original, viewModel.requestVncPane(thread, target, transport))
    }

    @Test
    fun agentVncRequestUsesItsConversationWithoutReplacingWayland() {
        val viewModel = AgentViewportViewModel()
        val thread = AgentViewportThreadId("shared")
        val other = AgentViewportThreadId("other")
        val target = AgentVncTarget("mac.local", 5900, AgentVncAuthentication.MAC_ACCOUNT)
        viewModel.openWayland(thread)
        val wayland = viewModel.state.value.visibleViewport?.pane
        val direct = suspend { AgentVncTransport.Direct }

        assertThrows(IllegalStateException::class.java) { viewModel.requestVncPane(other, target, direct) }
        val requested = viewModel.requestVncPane(thread, target, direct)
        assertEquals(requested, viewModel.requestVncPane(thread, target, direct))
        assertThrows(IllegalStateException::class.java) {
            viewModel.requestVncPane(thread, target.copy(host = "other.local"), direct)
        }

        assertEquals(wayland, viewModel.state.value.visibleViewport?.pane)
        viewModel.presentVncPane(thread, requested.pane)
        val state = viewModel.state.value
        assertEquals(requested.pane, state.visibleViewport?.pane)
        assertTrue(state.workspaces.getValue(thread).panes.all.contains(wayland))
        assertEquals(
            AgentWebPresentation.Workspace(thread, AgentPanelState.ICON, AgentWebSurface.Vnc(target.host)),
            state.webPresentation,
        )
        assertTrue(viewModel.setLayout(thread, AgentViewportLayout.MINIMIZED))
        assertEquals(AgentWebTaskType.VNC, (viewModel.state.value.webPresentation as AgentWebPresentation.Minimized).task.type)
    }
}
