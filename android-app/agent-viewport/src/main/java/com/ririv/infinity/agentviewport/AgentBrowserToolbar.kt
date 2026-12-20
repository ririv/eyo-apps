package com.ririv.infinity.agentviewport

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ririv.infinity.displaypane.BrowserSiteMode
import com.ririv.infinity.displaypane.BrowserPageLayout
import com.ririv.infinity.displaypane.BrowserPageSettings
import com.ririv.infinity.displaypane.WebViewPaneCommand
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.nativecomposer.NativeControlButton
import com.ririv.infinity.nativecomposer.NativeIcon
import com.ririv.infinity.viewportchrome.ViewportChromeCoordinator
import com.ririv.infinity.viewportchrome.ViewportEditor
import com.ririv.infinity.viewportchrome.ViewportChromeScope

/** 原生浮动底栏高度；网页不为它预留不透明占位，截图仍只包含网页。 */
internal val AgentBrowserToolbarHeight = ViewportChromeCoordinator.BROWSER_BAR_HEIGHT_DP.dp

data class AgentBrowserToolbarLabels(
    val back: String,
    val forward: String,
    val reload: String,
    val stop: String,
    val address: String,
    val commandFailed: String,
)

data class AgentBrowserToolbarAppearance(
    val colors: ComposerPalette,
    val labels: AgentBrowserToolbarLabels,
)

/** 地址编辑与浏览器 URL 更新互斥，导航进度通知不能覆盖用户正在输入的草稿。 */
internal sealed interface AgentBrowserAddressState {
    data object Following : AgentBrowserAddressState
    data class Editing(val value: TextFieldValue) : AgentBrowserAddressState

    fun value(url: String): TextFieldValue = when (this) {
        Following -> TextFieldValue(url)
        is Editing -> value
    }
}

/** 按当前 Web 样式重建的原生页面栏，不属于悬浮助手，也不进入网页截图。 */
@Composable
internal fun AgentBrowserToolbar(
    threadId: AgentViewportThreadId,
    browser: AgentBrowserState,
    appearance: AgentBrowserToolbarAppearance,
    chrome: ViewportChromeCoordinator,
    settings: BrowserPageSettings,
    onSettingsChange: (BrowserPageSettings) -> Unit,
    onCommand: (WebViewPaneCommand) -> Boolean,
) {
    var editor by remember(threadId) { mutableStateOf<AgentBrowserAddressState>(AgentBrowserAddressState.Following) }
    var showSiteMenu by remember(threadId) { mutableStateOf(false) }
    val colors = appearance.colors
    val labels = appearance.labels
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val scope = remember(threadId) { ViewportChromeScope(threadId.value) }
    val chromeState by chrome.state.collectAsState()
    LaunchedEffect(chromeState.editing(ViewportEditor.ADDRESS)) {
        if (!chromeState.editing(ViewportEditor.ADDRESS) && editor is AgentBrowserAddressState.Editing) focus.clearFocus()
    }
    fun execute(command: WebViewPaneCommand): Boolean {
        val accepted = onCommand(command)
        if (!accepted) Toast.makeText(context, labels.commandFailed, Toast.LENGTH_SHORT).show()
        return accepted
    }
    fun navigate() {
        if (browser.loadingState == AgentBrowserLoadingState.DISCONNECTED) return
        val address = editor.value(browser.url).text.trim()
        if (address.isNotEmpty() && execute(WebViewPaneCommand.Navigate(address))) {
            focus.clearFocus()
            keyboard?.hide()
            editor = AgentBrowserAddressState.Following
        }
    }
    Box(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)
                .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .height(AgentBrowserToolbarHeight)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.widthIn(max = 672.dp).fillMaxWidth().height(42.dp)
                .background(colors.glass, RoundedCornerShape(16.dp))
                .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BrowserToolbarAction(labels.back, "arrow-left", browser.canGoBack, colors) { execute(WebViewPaneCommand.GoBack) }
            BrowserToolbarAction(labels.forward, "arrow-right", browser.canGoForward, colors) { execute(WebViewPaneCommand.GoForward) }
            BasicTextField(
                value = editor.value(browser.url),
                onValueChange = { editor = AgentBrowserAddressState.Editing(it) },
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp).height(36.dp)
                    .background(colors.surface, RoundedCornerShape(11.dp))
                    .onFocusChanged {
                        chrome.focus(scope, ViewportEditor.ADDRESS, it.isFocused)
                        editor = if (it.isFocused) {
                            AgentBrowserAddressState.Editing(TextFieldValue(browser.url, TextRange(0, browser.url.length)))
                        } else AgentBrowserAddressState.Following
                    }
                    .semantics { contentDescription = labels.address },
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { navigate() }),
                decorationBox = { input ->
                    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) { input() }
                },
            )
            val loading = browser.loadingState == AgentBrowserLoadingState.LOADING
            BrowserToolbarAction(if (loading) labels.stop else labels.reload, if (loading) "stop" else "reload",
                browser.loadingState != AgentBrowserLoadingState.DISCONNECTED, colors) {
                execute(if (loading) WebViewPaneCommand.StopLoading else WebViewPaneCommand.Reload)
            }
            Box {
                BrowserToolbarAction(stringResource(R.string.agent_browser_site_menu), "ellipsis",
                    browser.loadingState != AgentBrowserLoadingState.DISCONNECTED, colors) { showSiteMenu = true }
                DropdownMenu(expanded = showSiteMenu, onDismissRequest = { showSiteMenu = false }, containerColor = colors.glass) {
                    val switchTo = if (settings.siteMode == BrowserSiteMode.DESKTOP) BrowserSiteMode.MOBILE else BrowserSiteMode.DESKTOP
                    val label = if (switchTo == BrowserSiteMode.MOBILE) R.string.agent_browser_request_mobile
                        else R.string.agent_browser_request_desktop
                    DropdownMenuItem(text = { Text(stringResource(label), color = colors.text) }, onClick = {
                        showSiteMenu = false
                        onSettingsChange(settings.copy(siteMode = switchTo))
                    })
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = colors.border)
                    for (layout in BrowserPageLayout.entries) {
                        val layoutLabel = when (layout) {
                            BrowserPageLayout.FIXED -> R.string.agent_browser_fixed_layout
                            BrowserPageLayout.FOLLOW_WINDOW -> R.string.agent_browser_follow_window_layout
                        }
                        val checked = settings.layout == layout
                        DropdownMenuItem(
                            text = { Text(stringResource(layoutLabel), color = colors.text) },
                            trailingIcon = {
                                if (checked) NativeIcon("check", colors.accent, Modifier.size(18.dp))
                                else Spacer(Modifier.size(18.dp))
                            },
                            modifier = Modifier.semantics { selected = checked },
                            onClick = {
                                showSiteMenu = false
                                onSettingsChange(settings.copy(layout = layout))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserToolbarAction(label: String, icon: String, enabled: Boolean, colors: ComposerPalette, onClick: () -> Unit) {
    NativeControlButton(label, enabled, Modifier.size(36.dp).alpha(if (enabled) 1f else .35f), onClick = onClick) {
        NativeIcon(icon, colors.secondary, Modifier.size(if (icon == "stop") 16.dp else 19.dp))
    }
}
