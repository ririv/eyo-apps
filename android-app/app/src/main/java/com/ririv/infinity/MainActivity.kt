package com.ririv.infinity

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Display
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.ririv.infinity.agentviewport.AgentVncConnectionCard
import com.ririv.infinity.agentviewport.AgentVncTransport
import com.ririv.infinity.agentviewport.AgentViewportContainer
import com.ririv.infinity.agentviewport.AgentViewportHeaderUi
import com.ririv.infinity.agentviewport.AgentViewportHeaderBubbleColors
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportWindowColors
import com.ririv.infinity.agentviewport.AgentViewportMainScreen
import com.ririv.infinity.debug.AgentViewportDebugController
import com.ririv.infinity.ui.remotedesktop.LanVncDialog
import com.ririv.infinity.ui.theme.AppTheme
import com.ririv.infinity.ui.theme.AppThemeTokens
import com.ririv.infinity.webui.WebUiScreen
import com.ririv.infinity.webui.conversationLinkHash
import com.ririv.infinity.displaytools.BrowserDynamicToolBridge
import com.ririv.infinity.browser.BrowserHostClient
import com.ririv.infinity.browser.BrowserHostWorkspace
import com.ririv.infinity.androidviewinput.WindowFocusTouchHandoff
import com.ririv.infinity.nativecomposer.ComposerPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var browserWorkspace: BrowserHostWorkspace? = null
    private val chatTouchHandoff = WindowFocusTouchHandoff()
    private var conversationLink by mutableStateOf<String?>(null)
    private val agentSession get() = (application as InfinityApplication).agentSession
    private val agentViewportViewModel get() = agentSession.viewport
    private val localAdbViewModel get() = agentSession.androidControl
    private val agentViewportDebugController by lazy {
        AgentViewportDebugController(
            activity = this,
            viewModel = agentViewportViewModel,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        receiveConversationLink(intent)
        updateOrientation(resources.configuration)
        setContent {
            AppTheme {
                var androidImmersive by remember { mutableStateOf(false) }
                DisposableEffect(androidImmersive) {
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    val previousBehavior = controller.systemBarsBehavior
                    if (androidImmersive) {
                        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        controller.hide(WindowInsetsCompat.Type.systemBars())
                    } else controller.show(WindowInsetsCompat.Type.systemBars())
                    onDispose {
                        controller.systemBarsBehavior = previousBehavior
                        controller.show(WindowInsetsCompat.Type.systemBars())
                    }
                }
                val browserDynamicTools = remember {
                    BrowserDynamicToolBridge { sessionId ->
                        agentViewportViewModel.openBrowserSession(
                            // browser-driver 当前以 thread id 作为 session id。
                            threadId = AgentViewportThreadId(sessionId.value),
                            sessionId = sessionId,
                        )
                    }
                }
                val browserHost = remember(browserDynamicTools) {
                    BrowserHostWorkspace(this@MainActivity, this@MainActivity,
                        BrowserHostClient(applicationContext), browserDynamicTools::bindBrowserSession,
                        browserDynamicTools::failBrowserStartup)
                }
                DisposableEffect(browserHost) {
                    browserWorkspace = browserHost
                    onDispose { browserWorkspace = null }
                }
                val workspaceWindowToken by browserHost.workspaceWindowToken.collectAsState()

                val viewportHeader = remember { AgentViewportHeaderUi() }
                val appTheme = agentSession.appTheme
                val themePreference by appTheme.preference.collectAsState()
                val uiMode = LocalConfiguration.current.uiMode
                val headerBubbleColors = remember(appTheme, themePreference, uiMode) {
                    val palette = ComposerPalette.parse(appTheme.palette(themePreference))
                    AgentViewportHeaderBubbleColors(palette.glass, palette.secondary)
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = AppThemeTokens.colors.background
                ) {
                    AgentViewportContainer(
                        viewModel = agentViewportViewModel,
                        waylandTouchMode = agentSession.waylandInput.mode,
                        viewportHeader = viewportHeader,
                        colors = AgentViewportWindowColors(
                            AppThemeTokens.colors.background,
                            AppThemeTokens.colors.foreground,
                            headerBubble = headerBubbleColors,
                            androidNavigationSurface = AppThemeTokens.colors.androidViewportNavigation,
                        ),
                        browserHost = browserHost,
                        onBrowserStartupFailure = browserDynamicTools::failBrowserStartup,
                        androidDisplayBackend = localAdbViewModel,
                        onAndroidImmersiveChanged = { androidImmersive = it },
                        onAndroidWindowHandoff = { thread, task, direction ->
                            lifecycleScope.launch {
                                try { agentSession.androidWindowHandoff.execute(thread, task, direction) }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) {
                                    Toast.makeText(this@MainActivity, error.message ?: getString(
                                        com.ririv.infinity.agentviewport.R.string.agent_viewport_handoff_failed,
                                    ), Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        agentScreen = { mainScreen ->
                            WebUiScreen(
                                agentSession = agentSession,
                                viewportHeader = viewportHeader,
                                browserDynamicTools = browserDynamicTools,
                                backgroundMain = { moveTaskToBack(true) },
                                modifier = Modifier.fillMaxSize(),
                                mainScreen = mainScreen,
                                workspaceWindowToken = workspaceWindowToken,
                                conversationLink = conversationLink,
                                onConversationLinkDelivered = { link ->
                                    if (conversationLink == link) conversationLink = null
                                },
                            )
                        }
                    )
                    if (BuildConfig.VNC_ENABLED) {
                        AgentVncConnectionCard(agentViewportViewModel)
                        val showsLanDesktopPicker by agentSession.showsLanDesktopPicker.collectAsState()
                        if (showsLanDesktopPicker) {
                            LanVncDialog(
                                onDismiss = { agentSession.showLanDesktopPicker(false) },
                                onConnect = { target ->
                                    agentSession.showLanDesktopPicker(false)
                                    lifecycleScope.launch {
                                        agentViewportViewModel.requestProfileVnc(target) { AgentVncTransport.Direct }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveConversationLink(intent)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (chatTouchHandoff.defer(event) {
                !hasWindowFocus() && browserWorkspace?.yieldWindowedToChat(event.rawX.toInt(), event.rawY.toInt()) == true
            }) return true
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) deliverChatTouchOnNextFrame()
    }

    private fun deliverChatTouchOnNextFrame() {
        window.decorView.postOnAnimation {
            if (hasWindowFocus()) chatTouchHandoff.deliver { super.dispatchTouchEvent(it) }
        }
    }

    private fun receiveConversationLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        conversationLinkHash(intent.dataString, BuildConfig.APP_LINK_SCHEME)?.let { conversationLink = it }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // 交给父类向 Compose 和现有 View 树分发配置；不重建 WebView 或重载页面。
        super.onConfigurationChanged(newConfig)
        updateOrientation(newConfig)
        // 不再重建 Activity 后，系统栏的深浅色外观也要在原窗口重新计算。
        enableEdgeToEdge()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        updateOrientation(newConfig)
    }

    @Suppress("DEPRECATION")
    private fun updateOrientation(config: Configuration) {
        val mode = if (!isInMultiWindowMode && windowManager.defaultDisplay.displayId == Display.DEFAULT_DISPLAY) {
            MainWindowMode.PRIMARY_FULLSCREEN
        } else MainWindowMode.SYSTEM_MANAGED
        val orientation = mainWindowRequestedOrientation(mode, config.smallestScreenWidthDp)
        if (requestedOrientation != orientation) requestedOrientation = orientation
    }

    override fun onStart() {
        super.onStart()
        agentSession.floating.setMainVisible(isOnMainDisplay())
        localAdbViewModel.onForeground()
        agentViewportDebugController.start()
    }

    override fun onStop() {
        chatTouchHandoff.clear()
        agentSession.floating.setMainVisible(false)
        localAdbViewModel.onBackground()
        agentViewportDebugController.stop()
        super.onStop()
    }

    @Suppress("DEPRECATION")
    private fun isOnMainDisplay() = (if (android.os.Build.VERSION.SDK_INT >= 30) display?.displayId
        else windowManager.defaultDisplay.displayId) == Display.DEFAULT_DISPLAY
}
