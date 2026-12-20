package com.ririv.infinity.browser

import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.accessibilityservice.AccessibilityServiceInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.util.Size
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.EditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.agentviewport.AgentBrowserToolbarAppearance
import com.ririv.infinity.agentviewport.AgentBrowserToolbarLabels
import com.ririv.infinity.agentviewport.AgentBrowserWindowAction
import com.ririv.infinity.agentviewport.AgentBrowserWindowProjection
import com.ririv.infinity.MainActivity
import com.ririv.infinity.InfinityApplication
import com.ririv.infinity.agentviewport.AgentPanelState
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.browserdriver.BrowserDynamicToolCall
import com.ririv.infinity.browserdriver.BrowserDynamicToolResult
import com.ririv.infinity.browserdriver.BrowserDynamicToolRuntime
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.browserdriver.DriverSessionTransport
import com.ririv.infinity.nativecomposer.ComposerPalette
import com.ririv.infinity.floatingchat.NativeFloatingChatHost
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.viewportchrome.ViewportChromeCoordinator
import com.ririv.infinity.webui.AndroidAppTheme
import com.ririv.infinity.webui.FloatingAssistantPresentation
import com.ririv.infinity.webui.NativeAppServerClient
import com.ririv.infinity.webui.NativeThreadActivity
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserHostProcessInstrumentedTest {
    @Test fun normalWorkspaceOpensBrowserAndMinimizesWithSystemBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = instrumentation.targetContext.applicationContext as InfinityApplication
        val viewport = application.agentSession.viewport
        val file = File.createTempFile("browser-entry-test-", ".html", application.cacheDir).apply {
            writeText("""
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                  html{background:#0f7491}body{min-height:100vh;margin:0}
                  button,select{position:absolute;left:25vw;top:40vh;width:50vw;height:12vh}
                  #pulse{position:absolute;left:5vw;top:30vh;width:15vw;height:12vh;animation:pulse 1s step-end infinite}
                  @keyframes pulse{from{background:#eebd37}50%{background:#7142c6}}
                </style>
                <body>
                  <h1 id="viewport">BrowserEntryFixture</h1>
                  <div id="pulse"></div>
                  <button onclick="paint('#802a65');this.hidden=true;document.querySelector('select').hidden=false">Browser button</button>
                  <select hidden onchange="paint('#a33b16')">
                    <option>Browser option one</option><option>Browser option two</option>
                  </select>
                  <script>
                    let currentColor = '#0f7491';
                    function paint(color) { currentColor = color; reportViewport(); }
                    function reportViewport() {
                      let fixed = document.documentElement.clientWidth === 1280 && window.innerHeight === 800;
                      document.documentElement.style.background = fixed ? currentColor : '#be0734';
                      document.getElementById('viewport').textContent =
                        'Page viewport ' + document.documentElement.clientWidth + ' × ' + window.innerHeight;
                    }
                    addEventListener('resize', reportViewport);
                    reportViewport();
                  </script>
                </body>
            """.trimIndent())
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await("聊天完成初始化并选中会话") { viewport.state.value.activeThreadId != null }
                val id = checkNotNull(viewport.state.value.activeThreadId)
                lateinit var chatEditor: EditText
                scenario.onActivity { activity ->
                    chatEditor = EditText(activity).apply {
                        hint = "Chat focus fixture"
                        isSingleLine = true
                    }
                    activity.addContentView(chatEditor, FrameLayout.LayoutParams(220, 84, Gravity.LEFT or Gravity.BOTTOM)
                        .apply { leftMargin = 20; bottomMargin = 120 })
                    viewport.openBrowser(id, BrowserSessionId("browser-host-normal-entry"), Uri.fromFile(file).toString(), "Browser entry fixture")
                    // 测试小窗角落，不要从默认全屏的系统手势区域起手。
                    check(viewport.setLayout(id, AgentViewportLayout.WINDOWED))
                }
                waitForForeground("InfinityBrowserInput", LinkedBlockingQueue())
                check(appProcesses().contains(":browser")) { "日常浏览器没有运行在独立进程" }
                if (Build.VERSION.SDK_INT >= 30) {
                    val host = checkNotNull(browserWindowDetails())
                    val origin = checkNotNull(Regex("""mAttrs=\{\((-?\d+),(-?\d+)\)""").find(host)) { host }
                    val frame = checkNotNull(Regex("""frame=\[(-?\d+),(-?\d+)\]\[""").find(host)) { host }
                    assertEquals("应用浮动窗口不重复扣状态栏", origin.groupValues.drop(1), frame.groupValues.drop(1))
                }
                val original = waitForPageColor(Color.rgb(15, 116, 145))
                check(original.left > 0 && original.width() < instrumentation.targetContext.resources.displayMetrics.widthPixels) {
                    "验收网页没有进入小窗：$original"
                }
                // DOM 属于虚拟屏；按夹具内百分比和可见纹理外框计算主屏触点，不读取副屏无障碍坐标。
                val click = Point(original.centerX(), original.top + (original.height() * .46).toInt())
                val windowBefore = checkNotNull(browserWindowDetails()).lineSequence().first().substringAfter("Window{")
                val editorOrigin = IntArray(2)
                scenario.onActivity { chatEditor.getLocationOnScreen(editorOrigin) }
                shell("input tap ${editorOrigin[0] + 90} ${editorOrigin[1] + 40}")
                waitForForeground("MainActivity", LinkedBlockingQueue())
                await("首次点聊天即打开键盘") {
                    var editing = false
                    scenario.onActivity {
                        editing = chatEditor.hasFocus() &&
                            ViewCompat.getRootWindowInsets(chatEditor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
                    }
                    editing
                }
                waitForPageColor(Color.rgb(15, 116, 145))
                assertEquals(windowBefore, browserWindowDetails()?.lineSequence()?.first()?.substringAfter("Window{"))
                waitForPageColor(Color.rgb(238, 189, 55), original)
                waitForPageColor(Color.rgb(113, 66, 198), original)
                shell("input keyevent 4")
                shell("input tap ${click.x} ${click.y}")
                val clicked = waitForPageColor(Color.rgb(128, 42, 101))
                waitForForeground("InfinityBrowserInput", LinkedBlockingQueue())
                assertTrue("点击网页不能改变窗口的外框", kotlin.math.abs(clicked.width() - original.width()) < 32)
                shell("input tap ${click.x} ${click.y}")
                val option = chromeBounds("Browser option two", requireClickable = false)
                shell("input tap ${option.centerX()} ${option.centerY()}")
                val selectionColor = Color.rgb(163, 59, 22)
                val tapped = waitForPageColor(selectionColor)
                val deltaX = (tapped.width() * .19).toInt()
                val deltaY = (tapped.height() * .19).toInt()
                val inset = (18 * application.resources.displayMetrics.density).toInt()
                // 等比画面可能上下留边，缩放手势应从原生窗口的角落起手。
                val windowFrame = browserInputFrame()
                val start = Point(windowFrame.right - inset, windowFrame.bottom - inset)
                shell("input swipe ${start.x} ${start.y} ${start.x - deltaX} ${start.y - deltaY} 700")
                val shrunk = waitForPageColor(selectionColor) { it.width() <= tapped.width() - deltaX / 2 }
                assertTrue("小窗必须等比缩放", kotlin.math.abs(
                    shrunk.width().toDouble() / shrunk.height() - tapped.width().toDouble() / tapped.height(),
                ) < .06)
                val green = Color.rgb(42, 203, 96)
                val settled = browserInputFrame()
                val dock = Rect(maxOf(settled.left, settled.right - inset * 5), settled.top,
                    settled.right, minOf(settled.top + inset * 2, settled.bottom))
                val collapsedDot = waitForPageColor(green, dock)
                // 点实际渲染的绿点，而不是只按辅助功能里的透明命中区。
                shell("input tap ${collapsedDot.centerX()} ${collapsedDot.centerY()}")
                val expandedDot = waitForPageColor(green, dock) {
                    it.width() > collapsedDot.width()
                }
                shell("input tap ${expandedDot.centerX()} ${expandedDot.centerY()}")
                await("红绿灯放大浏览器") { viewport.state.value.workspaces[id]?.presentation?.layout == AgentViewportLayout.FULLSCREEN }
                waitForPageColor(selectionColor) { it.width() > original.width() + deltaX / 2 }
                waitForForeground("InfinityBrowserInput", LinkedBlockingQueue())
                shell("input keyevent 4")
                waitForForeground("MainActivity", LinkedBlockingQueue())
                await("收起日常浏览器") { viewport.state.value.workspaces[id]?.presentation?.layout == AgentViewportLayout.MINIMIZED }
                instrumentation.runOnMainSync { check(viewport.setLayout(id, AgentViewportLayout.WINDOWED)) }
                waitForForeground("InfinityBrowserInput", LinkedBlockingQueue())
                shell("input keyevent 4")
                waitForForeground("MainActivity", LinkedBlockingQueue())
            }
        } finally { file.delete() }
    }

    @Test fun browserResizeMovesTheTextureBeforeTheInputWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = instrumentation.targetContext.applicationContext as InfinityApplication
        val viewport = application.agentSession.viewport
        val thread = AgentViewportThreadId("browser-host-resize-test")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 等与聊天进程的启动竞争结束，再开启只属于测试的离线页面。
            await("聊天窗口已显示") { shell("dumpsys window").lineSequence().any {
                it.contains("mCurrentFocus=") && it.contains("${application.packageName}/com.ririv.infinity.MainActivity")
            } }
            await("聊天已同步当前会话") { viewport.state.value.activeThreadId != null }
            try {
                // 聊天首次同步可能清掉测试线程的选中状态。只在它确实被清掉后重新选中。
                await("本地测试网页进入可见小窗") {
                    if (viewport.state.value.activeThreadId != thread) scenario.onActivity {
                        viewport.openDebugBrowser(thread, "file:///android_asset/agent-viewport-debug.html")
                        check(viewport.setPanel(thread, AgentPanelState.ICON))
                        check(viewport.setLayout(thread, AgentViewportLayout.WINDOWED))
                    }
                    browserWindowDetails()?.contains("mHasSurface=true") == true
                }
                val originalInput = browserInputFrame()
                assertEquals("桌面小窗的外框沿用网页画布的 8:5 比例",
                    originalInput.width() * 5.0 / 8, originalInput.height().toDouble(), 2.0)
                // 本地网页的蓝色渐变只出现在内容纹理，不能把空外框当成网页首帧。
                fun waitForTexture(matches: (Rect) -> Boolean = { true }) = waitForPagePixels(
                    "浏览器调试页的蓝色纹理", originalInput, { pixel ->
                        val red = Color.red(pixel)
                        val blue = Color.blue(pixel)
                        red < 110 && blue > 80 && blue - red >= 35 && Color.green(pixel) < 140
                    }, matches,
                )
                val originalTexture = waitForTexture()
                val inset = (12 * application.resources.displayMetrics.density).toInt()
                val start = Point(originalInput.left + inset, originalInput.bottom - inset)
                val deltaX = originalInput.width() / 5
                val end = Point(start.x + deltaX, start.y - originalInput.height() / 5)
                val downTime = SystemClock.uptimeMillis()
                fun touch(action: Int, at: Point) {
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                        at.x.toFloat(), at.y.toFloat(), 0)
                    try {
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
                    } finally { event.recycle() }
                }
                touch(MotionEvent.ACTION_DOWN, start)
                val draggedTexture = try {
                    touch(MotionEvent.ACTION_MOVE, end)
                    waitForTexture { it.width() <= originalTexture.width() - deltaX / 2 }.also {
                        assertEquals("拖动中只改变画面，不重排系统输入窗", originalInput, browserInputFrame())
                    }
                } finally { touch(MotionEvent.ACTION_UP, end) }
                await("松手后提交最终输入窗边界") { browserInputFrame().width() <= originalInput.width() - deltaX / 2 }
                val resizedInput = browserInputFrame()
                assertEquals(resizedInput.width() * 5.0 / 8, resizedInput.height().toDouble(), 2.0)
                // 截图按网格采样；颜色边缘的一两个采样点不等于外框发生跳变。
                waitForTexture {
                    maxOf(kotlin.math.abs(it.left - draggedTexture.left), kotlin.math.abs(it.right - draggedTexture.right),
                        kotlin.math.abs(it.top - draggedTexture.top), kotlin.math.abs(it.bottom - draggedTexture.bottom)) <= 4
                }
                val density = application.resources.displayMetrics.density
                val previewDelta = resizedInput.width() - (156 * density).toInt()
                val fromX = resizedInput.left + inset
                val fromY = resizedInput.bottom - inset
                shell("input swipe $fromX $fromY ${fromX + previewDelta} ${fromY - previewDelta * 5 / 8} 600")
                await("小窗缩到仅预览尺寸") { browserInputFrame().width() < 160 * density }
                val previewInput = browserInputFrame()
                // 即使提示已消失，点按画面仍能跨过阈值放大，而不是只增加一两个像素。
                SystemClock.sleep(2_300)
                shell("input tap ${previewInput.centerX()} ${previewInput.centerY()}")
                await("点预览恢复到可操作大小") { kotlin.math.abs(browserInputFrame().width() - 200 * density) < 2f }
                // 本测试的独立会话没有聊天标题栏；返回等待期间以及结束后都必须保留窗口。
                waitForForeground("InfinityBrowserInput", LinkedBlockingQueue())
                val settled = browserInputFrame()
                shell("input keyevent 4")
                SystemClock.sleep(3_300)
                val state = viewport.state.value
                // 主聊天初始化可以切回真实会话；无论选中哪个会话，都不应提交调试副屏的最小化。
                assertEquals(AgentViewportLayout.WINDOWED, state.workspaces[thread]?.presentation?.layout)
                if (state.activeThreadId == thread) assertEquals(settled, browserInputFrame())
            } finally { scenario.onActivity { viewport.removeThread(thread) } }
        }
    }

    @Test fun chatPanelFollowsTheFullscreenBrowserWindowAndKeepsItsEditor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val session = BrowserSessionId("browser-chat-window-parent")
        val client = BrowserHostClient(context)
        val states = LinkedBlockingQueue<BrowserHostClient.PageStatus>()
        val failures = LinkedBlockingQueue<String>()
        val draft = mutableStateOf("testdraft")
        val editorFocused = mutableStateOf(false)
        var floating: NativeFloatingChatHost? = null
        var binding: AutoCloseable? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val theme = AndroidAppTheme(activity)
                    val presentation = FloatingAssistantPresentation(activity, theme::palette, theme::commandPalette)
                    val thread = NativeAppServerClient.ThreadSummary(session.value, "Browser chat fixture", NativeThreadActivity.IDLE, false)
                    val host = NativeFloatingChatHost(activity, ViewportChromeCoordinator(),
                        PrimaryScreenPassiveOverlay(activity),
                        composer = {
                            BasicTextField(draft.value, { draft.value = it },
                                Modifier.fillMaxWidth().height(36.dp).onFocusChanged { editorFocused.value = it.isFocused })
                        },
                        emit = {},
                    )
                    floating = host
                    host.bindHost(activity.findViewById<FrameLayout>(android.R.id.content))
                    host.handle(presentation.projection(thread, listOf(thread), "composer", null) {
                        com.ririv.infinity.floatingchat.FloatingRowStatus.NONE
                    }
                        .put("presentation", "workspace").put("action", "configure").put("inputMode", "compose"))
                    activity.lifecycleScope.launch {
                        client.workspaceWindowToken.collect(host::setWorkspaceWindowToken)
                    }
                    val target = client.driverTarget(session, Size(480, 640), states::add) { }
                    binding = target.attachSession(object : DriverSessionTransport {
                        override fun send(message: String) = Unit
                        override fun setIncomingMessageHandler(handler: ((String) -> Unit)?) = Unit
                        override fun close() = Unit
                    }, session.value)
                }
                assertEquals(BrowserHostClient.PageStatus.Opened, states.poll(10, TimeUnit.SECONDS))
                scenario.onActivity { activity ->
                    val display = activity.resources.displayMetrics
                    val frame = Rect(0, 200, display.widthPixels, display.heightPixels - 200)
                    val chrome = AgentBrowserWindowProjection(frame, Color.BLACK, frame,
                        Rect(frame.centerX() - 50, 200, frame.centerX() + 50, 300), AgentViewportLayout.FULLSCREEN,
                        null, true, AgentViewportThreadId(session.value), emptyList(), null, null, false)
                    client.present(activity, session, frame, true, onFailed = { failures.add(it) }, chrome = chrome)
                }
                val packageName = context.packageName
                await("聊天窗口附着到浏览器且可见") {
                    failures.poll()?.let { error(it) }
                    shell("dumpsys window windows").split(Regex("""(?m)^\s*Window #\d+ Window""")).any { block ->
                        block.lineSequence().first().contains("Panel:$packageName/") &&
                            block.lineSequence().any { it.contains("mParentWindow=") && it.contains("InfinityBrowserVisual") } &&
                            block.contains("mHasSurface=true") &&
                            !block.lineSequence().firstOrNull { it.contains("mAttrs=") }.orEmpty().contains("alpha=0.0")
                    }
                }
                val editor = chromeBounds("testdraft", requireClickable = false)
                shell("input tap ${editor.centerX()} ${editor.centerY()}")
                await("前置聊天编辑框获得焦点") { editorFocused.value }
                shell("input text x")
                await("前置聊天窗口可编辑原有草稿") { draft.value.length == "testdraft".length + 1 }
            } finally {
                instrumentation.runOnMainSync {
                    floating?.close()
                    client.hide()
                    client.close()
                    binding?.close()
                }
            }
        }
    }

    private fun browserWindowDetails(): String? {
        return shell("dumpsys window windows").split(Regex("""(?m)^\s*Window #\d+ Window""")).firstOrNull { block ->
            block.lineSequence().first().substringAfter(" u0 ", "").startsWith("InfinityBrowserInput")
        }
    }

    private fun browserInputFrame(): Rect {
        val details = checkNotNull(browserWindowDetails())
        val values = checkNotNull(Regex("""frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""").find(details))
            .groupValues.drop(1).map(String::toInt)
        return Rect(values[0], values[1], values[2], values[3])
    }

    private fun waitForPageColor(color: Int, area: Rect? = null, matches: (Rect) -> Boolean = { true }): Rect =
        waitForPagePixels("网页已呈现目标颜色 #${color.toUInt().toString(16)}", area, { it == color }, matches)

    private fun waitForPagePixels(label: String, area: Rect?, pixelMatches: (Int) -> Boolean, matches: (Rect) -> Boolean): Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var found: Rect? = null
        await(label) {
            val bitmap = automation.takeScreenshot() ?: return@await false
            val bounds = Rect()
            try {
                val region = area ?: Rect(0, 0, bitmap.width, bitmap.height)
                val step = if (area == null) 8 else 2
                for (y in region.top until region.bottom step step) {
                    for (x in region.left until region.right step step) {
                        if (pixelMatches(bitmap.getPixel(x, y))) bounds.union(x, y, x + 1, y + 1)
                    }
                }
            } finally { bitmap.recycle() }
            (!bounds.isEmpty && matches(bounds)).also { if (it) found = bounds }
        }
        return checkNotNull(found)
    }

    private fun chromeBounds(text: String, requireClickable: Boolean = true): Rect {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val bounds = Rect()
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if ((!requireClickable || node.isClickable) && node.isEnabled &&
                (node.contentDescription?.toString() == text || node.text?.toString() == text ||
                    (!requireClickable && node.contentDescription?.toString()?.contains(text) == true))) return node
            for (i in 0 until node.childCount) {
                val result = node.getChild(i)?.let(::find)
                if (result != null) return result
            }
            return null
        }
        await("找到窗口控件：$text") {
            val roots = listOfNotNull(automation.rootInActiveWindow) + automation.windows.mapNotNull { it.root }
            val node = roots.asSequence().filter { it.packageName == instrumentation.targetContext.packageName }
                .mapNotNull(::find).firstOrNull() ?: return@await false
            node.getBoundsInScreen(bounds)
            !bounds.isEmpty
        }
        return bounds
    }

    @Test fun windowBackKeepsTheBrowserDriverAndPageAlive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("browser-window-test-", ".html", context.cacheDir).apply {
            writeText("""<meta name="viewport" content="width=device-width,initial-scale=1"><h1>独立窗口验收页</h1>""")
        }
        val session = BrowserSessionId("browser-host-window-regression")
        val states = LinkedBlockingQueue<BrowserHostClient.PageStatus>()
        val failures = LinkedBlockingQueue<String>()
        val dismissed = LinkedBlockingQueue<Unit>()
        val responses = LinkedBlockingQueue<BrowserDynamicToolResult>()
        val client = BrowserHostClient(context)
        lateinit var runtime: BrowserDynamicToolRuntime
        var binding: AutoCloseable? = null
        fun send(callId: String, tool: String, arguments: JSONObject): JSONObject {
            instrumentation.runOnMainSync {
                val namespace = JSONArray(runtime.dynamicToolsJson()).getJSONObject(0).getString("name")
                runtime.execute(BrowserDynamicToolCall(session.value, callId, namespace, tool, arguments.toString())) {
                    responses.add(it)
                }
            }
            val result = responses.poll(15, TimeUnit.SECONDS)
            check(result is BrowserDynamicToolResult.Completed) { "浏览器工具 $callId 未完成：$result" }
            return JSONObject(result.responseJson).also { assertTrue(it.toString(), it.getBoolean("success")) }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    runtime = BrowserDynamicToolRuntime { id ->
                        assertEquals(session, id)
                        check(binding == null) { "显示或隐藏窗口不能重新绑定浏览器工具" }
                        binding = runtime.bind(id, client.driverTarget(id, Size(480, 640), states::add) { })
                    }
                }
                try {
                    send("navigate", "webview", JSONObject().put("action", "navigate").put("url", Uri.fromFile(file).toString()))
                    assertEquals(BrowserHostClient.PageStatus.Opened, states.poll(10, TimeUnit.SECONDS))
                    scenario.onActivity { activity ->
                        val color = androidx.compose.ui.graphics.Color.DarkGray
                        client.present(activity, session, Rect(40, 300, 520, 940), true,
                            onFailed = { failures.add(it) },
                            onAction = { action ->
                                if (action == AgentBrowserWindowAction.Layout(AgentViewportLayout.MINIMIZED)) dismissed.add(Unit)
                            },
                            toolbar = AgentBrowserToolbarAppearance(
                                ComposerPalette(color, color, color, color, color, color, color, color, color),
                                AgentBrowserToolbarLabels("Go back", "Go forward", "Reload", "Stop", "Test address", "Failed"),
                            ),
                        )
                    }
                    waitForForeground("InfinityBrowserInput", failures)
                    val requested = com.ririv.infinity.displaypane.DisplayPaneFrameSize.FitWithin(Size(320, 200))
                    val live = runBlocking { withContext(Dispatchers.Main) { client.captureFrame(session, requested) } }
                    try {
                        assertEquals(requested.resolve(live.sourceSize), Size(live.bitmap.width, live.bitmap.height))
                    } finally { live.bitmap.recycle() }
                    shell("input keyevent 4")
                    assertEquals(Unit, dismissed.poll(10, TimeUnit.SECONDS))
                    // 返回只发请求；主窗口决定有恢复入口后才允许隐藏。
                    waitForForeground("InfinityBrowserInput", failures)
                    instrumentation.runOnMainSync { client.hide() }
                    waitForForeground("MainActivity", failures)
                    val observed = send("observe-after-minimize", "dom", JSONObject().put("action", "observe"))
                    assertTrue(observed.toString(), observed.toString().contains("独立窗口验收页"))
                } finally {
                    instrumentation.runOnMainSync {
                        client.hide()
                        runtime.closeAll()
                        binding?.close()
                        client.close()
                    }
                }
            }
        } finally { file.delete() }
    }

    private fun waitForForeground(name: String, failures: LinkedBlockingQueue<String>) {
        await("前台切换到 $name") {
            failures.poll()?.let { error(it) }
            shell("dumpsys activity activities").lineSequence().any {
                it.contains("topResumedActivity") && it.contains(".MainActivity")
            } && shell("dumpsys window").lineSequence().any {
                it.contains("mCurrentFocus=") && it.contains(name)
            }
        }
    }

    private fun await(label: String, completed: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (completed()) return
            Thread.sleep(100)
        }
        error("未能完成：$label")
    }

    private fun appProcesses(): String = shell("ps -A -o NAME").lineSequence()
        .filter { it.startsWith(InstrumentationRegistry.getInstrumentation().targetContext.packageName) }.joinToString("\n")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }
}
