package com.ririv.infinity.webui.agenttools

import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.activity.compose.setContent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.MainActivity
import com.ririv.infinity.LocalAdbViewModel
import com.ririv.infinity.InfinityApplication
import com.ririv.infinity.agentviewport.AgentViewportContainer
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportPane
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentViewportWindowColors
import com.ririv.infinity.agentviewport.AgentViewportHeaderBubbleColors
import com.ririv.infinity.displaytools.AndroidDisplayDynamicToolBridge
import com.ririv.infinity.localadb.AdbCapabilityState
import com.ririv.infinity.localadb.AdbRecoveryState
import com.ririv.infinity.ui.theme.AppTheme
import com.ririv.infinity.ui.theme.AppThemeTokens
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import java.io.FileNotFoundException
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GodotPreviewToolTest {
    @Test
    fun replacesPreviewOnTheSameAndroidDisplay(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val project = Files.createTempDirectory(context.cacheDir.toPath(), "agent-godot-project-").toFile()
        try {
            project.resolve("project.godot").writeText(
                """
                config_version=5

                [application]

                config/name="Infinity Godot Preview"
                run/main_scene="res://main.tscn"

                [rendering]

                renderer/rendering_method="gl_compatibility"
                renderer/rendering_method.mobile="gl_compatibility"
                environment/defaults/default_clear_color=Color(0.2, 0.4, 0.6, 1)
                """.trimIndent(),
            )
            project.resolve("main.tscn").writeText(
                """
                [gd_scene load_steps=2 format=3]

                [ext_resource type="Script" path="res://main.gd" id="1"]

                [node name="Preview" type="Label"]
                offset_left = 64.0
                offset_top = 96.0
                text = "Infinity Godot Preview"
                script = ExtResource("1")
                """.trimIndent(),
            )
            val script = project.resolve("main.gd")
            fun writeSceneLog(message: String) =
                script.writeText("extends Label\n\nfunc _ready():\n\tpush_warning(\"$message\")\n")
            writeSceneLog("Infinity Godot preview test ready")

            val threadId = "godot-preview-test"
            val call = JSONObject()
                .put("threadId", threadId)
                .put("turnId", "test-turn")
                .put("namespace", "godot")
                .put("tool", "preview")
                .put("arguments", JSONObject().put("path", "."))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var viewport: AgentViewportViewModel
                lateinit var control: LocalAdbViewModel
                scenario.onActivity { activity ->
                    val models = ViewModelProvider(activity)
                    viewport = models[AgentViewportViewModel::class.java]
                    val session = (activity.application as InfinityApplication).agentSession
                    control = session.androidControl
                    // 仪器测试使用独立会话，避免 WebView 的真实会话选择覆盖它。
                    activity.setContent {
                        AppTheme {
                            val colors = AppThemeTokens.colors
                            AgentViewportContainer(
                                viewport,
                                androidx.compose.runtime.remember { com.ririv.infinity.agentviewport.AgentViewportHeaderUi() },
                                AgentViewportWindowColors(
                                    colors.background,
                                    colors.foreground,
                                    AgentViewportHeaderBubbleColors(
                                        colors.background.copy(alpha = .7f),
                                        colors.foreground,
                                    ),
                                    androidNavigationSurface = colors.androidViewportNavigation,
                                ),
                                waylandTouchMode = session.waylandInput.mode,
                                androidDisplayBackend = control,
                                agentScreen = {},
                            )
                        }
                    }
                }
                if (control.privilegedSource == LocalAdbViewModel.PrivilegedSource.ADB) {
                    withTimeout(15_000) {
                        control.recovery.state.first { it is AdbCapabilityState.Enabled && it.connection is AdbRecoveryState.Connected }
                    }
                }
                val display = AndroidDisplayDynamicToolBridge(
                    viewport, control::requireDisplayBackend, { null }, control::readDisplayUiTree,
                )
                val displayIds = mutableListOf<Int>()
                val iconReports = Channel<Pair<AndroidDisplayTaskId, Bitmap?>>(Channel.UNLIMITED)
                val provider = createGodotPreviewTool(context, { owner ->
                    display.prepareLocalActivity(owner, "Godot 预览").also(displayIds::add)
                }, { owner, id, bitmap ->
                    viewport.setAndroidTaskIcon(owner, id, bitmap)
                    iconReports.trySend(id to bitmap)
                }) { payload ->
                    val request = JSONObject(payload)
                    assertEquals("thread/read", request.getString("method"))
                    assertEquals(threadId, request.getJSONObject("params").getString("threadId"))
                    JSONObject().put("id", request.getString("id")).put("result", JSONObject().put(
                        "thread", JSONObject().put("id", threadId).put("cwd", project.absolutePath),
                    )).toString()
                }
                val tools = AndroidPlatformTools(listOf(provider))
                val first = JSONObject(tools.execute(call.toString()))
                assertTrue(first.toString(), first.getBoolean("success"))
                assertTrue(first.toString(), first.toString().contains("Infinity Godot preview test ready"))
                fun isGodotIcon(icon: Bitmap): Boolean =
                    (0 until icon.width step 4).any { x ->
                        (0 until icon.height step 4).any { y -> icon.getPixel(x, y) == 0xff478cbf.toInt() }
                    }
                val (firstIconId, firstIcon) = withTimeout(8_000) { iconReports.receive() }
                assertNull(firstIcon)
                suspend fun awaitGodotTask(id: AndroidDisplayTaskId) = withTimeout(8_000) {
                    viewport.state.map { state ->
                        val tasks = (state.visibleViewport?.pane as? AgentViewportPane.Android)?.tasks
                        tasks?.windows?.firstOrNull { it.label == "Godot" && it.id == tasks.focused && it.id == id }
                    }.filterNotNull().first()
                }
                val godotTask = awaitGodotTask(firstIconId)
                assertTrue(isGodotIcon(requireNotNull(godotTask.icon)))
                val owner = AgentViewportThreadId(threadId)
                val displayControl = viewport.requireAndroidDisplay(owner)
                val canvas = displayControl.geometry()
                lateinit var expectedCanvas: Size
                var expectedNavigationColor = 0
                scenario.onActivity { activity ->
                    val root = activity.window.decorView
                    val bottomInset = requireNotNull(ViewCompat.getRootWindowInsets(root))
                        .getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars() or
                            WindowInsetsCompat.Type.displayCutout()).bottom
                    expectedCanvas = Size(root.width, root.height - bottomInset)
                    val systemDark = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    expectedNavigationColor = if (systemDark) 0xff222328.toInt() else 0xffeceef1.toInt()
                }
                assertEquals(expectedCanvas, Size(canvas.info.width, canvas.info.height))
                suspend fun assertFullscreenReachesBothEdges() = withTimeout(4_000) {
                    // 画布 ID 不变并不能证明 TextureView 已清掉小窗的变换；直接检查屏幕像素。
                    while (true) {
                        val shot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                        val fillsWidth = try {
                            val navColor = if (shot.height > expectedCanvas.height) {
                                shot.getPixel(0, expectedCanvas.height)
                            } else null
                            (navColor == null || navColor == expectedNavigationColor) && listOf(2, 3, 4).count { step ->
                                val y = expectedCanvas.height * step / 6
                                val center = shot.getPixel(expectedCanvas.width / 2, y)
                                center != navColor &&
                                    shot.getPixel(0, y) == center && shot.getPixel(expectedCanvas.width - 1, y) == center
                            } >= 2
                        } finally { shot.recycle() }
                        if (fillsWidth) break
                        delay(120)
                    }
                }
                assertFullscreenReachesBothEdges()
                scenario.onActivity { assertTrue(viewport.setLayout(owner, AgentViewportLayout.WINDOWED)) }
                delay(400)
                assertEquals(canvas.id, displayControl.geometry().id)
                scenario.onActivity { assertTrue(viewport.setLayout(owner, AgentViewportLayout.FULLSCREEN)) }
                delay(600)
                assertEquals(AgentViewportLayout.FULLSCREEN, viewport.state.value.visibleViewport?.layout)
                assertEquals(canvas.id, displayControl.geometry().id)
                assertFullscreenReachesBothEdges()
                // 在指定验收机上加一个真实应用，走同一个副屏和用户点击路径。
                InstrumentationRegistry.getArguments().getString("viewportTaskCompanion")?.let { component ->
                    viewport.requireAndroidDisplay(AgentViewportThreadId(threadId)).launch(component)
                    val companion = withTimeout(8_000) {
                        viewport.state.map { state ->
                            val tasks = (state.visibleViewport?.pane as? AgentViewportPane.Android)?.tasks
                            tasks?.windows?.takeIf { windows -> windows.any { it.id == godotTask.id } }
                                ?.firstOrNull { it.id == tasks.focused && it.id != godotTask.id }
                        }.filterNotNull().first()
                    }
                    assertEquals(godotTask.id.displayId, companion.id.displayId)
                    val ui = instrumentation.uiAutomation
                    var gripX = 0
                    var gripY = 0
                    var secondX = 0
                    var bubbleY = 0
                    scenario.onActivity { activity ->
                        val root = activity.window.decorView
                        // 使用正式界面 Android 副屏的沉浸模式，不点到主屏无线调试提示。
                        WindowCompat.getInsetsController(activity.window, root).apply {
                            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                            hide(WindowInsetsCompat.Type.systemBars())
                        }
                        val safe = requireNotNull(ViewCompat.getRootWindowInsets(root))
                            .getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                        val density = root.resources.displayMetrics.density
                        gripX = (safe.left + root.width - safe.right) / 2
                        gripY = safe.top + (24 * density).toInt()
                        secondX = gripX + (26 * density).toInt()
                        bubbleY = safe.top + (60 * density).toInt()
                    }
                    delay(6_000)
                    ui.tap(gripX, gripY)
                    delay(350)
                    ui.tap(secondX, bubbleY) // 当前 QQ 在左，Godot 在右。
                    withTimeout(8_000) {
                        viewport.state.first { (it.visibleViewport?.pane as? AgentViewportPane.Android)?.tasks?.focused == godotTask.id }
                    }
                    delay(350)
                    ui.tap(secondX, bubbleY) // 切换后 QQ 变成右侧的后台任务。
                    withTimeout(8_000) {
                        viewport.state.first { (it.visibleViewport?.pane as? AgentViewportPane.Android)?.tasks?.focused == companion.id }
                    }
                }
                val marker = "user://${project.name}.restart"
                val settings = project.resolve("project.godot")
                settings.writeText(settings.readText().replace(
                    "[application]", "[application]\n\nconfig/icon=\"res://game-badge.svg\"",
                ))
                val badge = project.resolve("game-badge.svg")
                badge.writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16"><rect width="16" height="16" fill="#D13976"/></svg>""")
                script.writeText(
                    """
                    extends Label

                    func _ready():
                        if FileAccess.file_exists("$marker"):
                            DirAccess.remove_absolute("$marker")
                            push_warning("Infinity Godot engine restarted")
                        else:
                            push_warning("Infinity Godot replacement ready")
                            get_tree().create_timer(2.0).timeout.connect(_restart_once)

                    func _restart_once():
                        var flag = FileAccess.open("$marker", FileAccess.WRITE)
                        flag.store_string("done")
                        flag.close()
                        OS.set_restart_on_exit(true)
                        get_tree().quit()
                    """.trimIndent(),
                )
                val second = JSONObject(tools.execute(call.toString()))
                assertTrue(second.toString(), second.getBoolean("success"))
                assertTrue(second.toString(), second.toString().contains("Infinity Godot replacement ready"))
                val (gameIconId, decodedIcon) = withTimeout(8_000) { iconReports.receive() }
                val gameIcon = requireNotNull(decodedIcon)
                assertEquals(0xffd13976.toInt(), gameIcon.getPixel(gameIcon.width / 2, gameIcon.height / 2))
                awaitGodotTask(gameIconId)

                assertEquals(2, displayIds.size)
                assertTrue(displayIds.first() > 0)
                assertEquals(displayIds.first(), displayIds.last())

                val preview = requireNotNull(context.cacheDir.listFiles()).single {
                    it.isDirectory && it.name.startsWith("godot-preview-")
                }
                withTimeout(15_000) {
                    while (true) {
                        // 重启时 Godot 可能先轮换启动日志，再创建新日志。
                        val text = try { preview.resolve("godot.log").readText() }
                        catch (_: FileNotFoundException) { "" }
                        if (text.contains("Infinity Godot engine restarted")) break
                        delay(250)
                    }
                }

                badge.writeText("""<svg xmlns="http://www.w3.org/2000/svg"><g></svg>""")
                writeSceneLog("Infinity Godot with broken icon still starts")
                val third = JSONObject(tools.execute(call.toString()))
                assertTrue(third.toString(), third.getBoolean("success"))
                assertTrue(third.toString(), third.toString().contains("Infinity Godot with broken icon still starts"))
                val brokenIconId = withTimeout(8_000) {
                    // 忽略上一份预览在引擎重启后送来的有效图标。
                    var report = iconReports.receive()
                    while (report.second != null) report = iconReports.receive()
                    report.first
                }
                assertEquals(displayIds.first(), brokenIconId.displayId)
                assertTrue(isGodotIcon(requireNotNull(awaitGodotTask(brokenIconId).icon)))
            }
        } finally {
            project.deleteRecursively()
        }
    }

    private fun UiAutomation.tap(x: Int, y: Int) {
        ParcelFileDescriptor.AutoCloseInputStream(executeShellCommand("input tap $x $y")).use { it.readBytes() }
    }
}
