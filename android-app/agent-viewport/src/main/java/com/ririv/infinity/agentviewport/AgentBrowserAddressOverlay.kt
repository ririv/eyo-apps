package com.ririv.infinity.agentviewport

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import com.ririv.infinity.displaypane.BrowserPageSettings
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.displaypane.WebViewPaneState
import com.ririv.infinity.viewportchrome.ViewportChromeCoordinator
import com.ririv.infinity.viewportchrome.ViewportChromeScope

/** Renders the shared address bar in the window that owns the browser keyboard. */
@Composable
fun AgentBrowserAddressOverlay(
    threadId: AgentViewportThreadId,
    state: WebViewPaneState,
    appearance: AgentBrowserToolbarAppearance,
    settings: BrowserPageSettings,
    onSettingsChange: (BrowserPageSettings) -> Unit,
    onCommand: (WebViewPaneCommand) -> Boolean,
) {
    val chrome = remember { ViewportChromeCoordinator() }
    val scope = remember(threadId) { ViewportChromeScope(threadId.value) }
    DisposableEffect(chrome, scope) {
        chrome.activate(scope)
        onDispose { chrome.deactivate(scope) }
    }
    val inset = WindowInsets.ime.getBottom(LocalDensity.current)
    SideEffect { chrome.onIme(inset) }
    AgentBrowserToolbar(threadId, state.toAgentBrowserState(), appearance, chrome, settings, onSettingsChange, onCommand)
}
