package com.ririv.infinity.agentviewport

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.ririv.infinity.displaypane.AndroidDisplayPane
import com.ririv.infinity.displaypane.DisplayPane
import com.ririv.infinity.displaypane.VirtualDisplayHostPane
import com.ririv.infinity.displaypane.WaylandDisplayPane
import com.ririv.infinity.guibridge.WaylandAgentInput
import com.ririv.infinity.guibridge.WaylandTouchMode
import kotlinx.coroutines.flow.StateFlow

/** 发布已创建窗口的控制能力，关闭窗口或宿主时才释放。 */
@Composable
internal fun AgentViewportRetainedBindings(
    threadId: AgentViewportThreadId,
    descriptor: AgentViewportPane,
    pane: DisplayPane,
    viewModel: AgentViewportViewModel,
    waylandTouchMode: StateFlow<WaylandTouchMode>,
) {
    val content = if (pane is VirtualDisplayHostPane) pane.content else pane
    when (descriptor) {
        is AgentViewportPane.Android -> {
            require(content is AndroidDisplayPane)
            val context = LocalContext.current
            DisposableEffect(content, threadId) {
                val binding = viewModel.bindAndroidDisplay(threadId, descriptor, content, content::captureSnapshot)
                val tasks = viewModel.bindAndroidTasks(threadId, content::closeDisplayTask, content::focusDisplayTask)
                onDispose { tasks.close(); binding.close() }
            }
            LaunchedEffect(content, threadId, descriptor.instanceId) {
                content.awaitDisplayLoss()
                if (viewModel.loseAndroidDisplay(threadId, descriptor.instanceId)) {
                    Toast.makeText(context, R.string.agent_viewport_android_disconnected, Toast.LENGTH_LONG).show()
                }
            }
        }
        is AgentViewportPane.Browser, is AgentViewportPane.DebugBrowser -> {
            require(content is AgentBrowserWorkspacePage)
            val requestedUrl = when (descriptor) {
                is AgentViewportPane.Browser ->
                    (descriptor.initialContent as? AgentBrowserInitialContent.Url)?.value
                is AgentViewportPane.DebugBrowser -> descriptor.url
            }
            LaunchedEffect(content, requestedUrl) {
                if (requestedUrl != null) content.setRequestedUrl(requestedUrl)
            }
            DisposableEffect(content, threadId) {
                val stateBinding = content.observeBrowserState { state ->
                    viewModel.updateBrowserState(threadId, descriptor, state.toAgentBrowserState())
                }
                val controls = viewModel.bindBrowserControl(threadId, descriptor, content::executeBrowserCommand)
                onDispose {
                    controls.close()
                    stateBinding.close()
                }
            }
        }
        is AgentViewportPane.Vnc -> {
            require(content is VncDisplayPane)
            DisposableEffect(content, threadId, descriptor.instanceId) {
                val binding = viewModel.bindVnc(threadId, descriptor, content)
                onDispose { binding.close() }
            }
        }
        is AgentViewportPane.Wayland -> {
            require(pane is VirtualDisplayHostPane && content is WaylandDisplayPane)
            val context = LocalContext.current
            // 跟随已创建的 Wayland 内容，不随副屏隐藏或切换窗口而解绑。
            LaunchedEffect(content, waylandTouchMode) {
                waylandTouchMode.collect { content.touchMode = it }
            }
            DisposableEffect(pane, descriptor.displayId) {
                val binding = viewModel.bindWaylandSession(
                    descriptor.displayId,
                    content::createClientChannel,
                    { timeoutMillis -> content.createWireProxy(context, timeoutMillis) },
                    { input ->
                        val pulse = input is WaylandAgentInput.Tap
                        pane.dispatchAgentPointer(input.x, input.y, pulse) { content.dispatchOutputInput(input) }
                    },
                    content::windowSnapshotJson,
                    content::focusWindow,
                )
                onDispose { binding.close() }
            }
        }
    }
}
