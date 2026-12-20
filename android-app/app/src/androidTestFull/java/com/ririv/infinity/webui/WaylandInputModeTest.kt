package com.ririv.infinity.webui

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.ririv.infinity.MainActivity
import com.ririv.infinity.agentviewport.AgentViewportContainer
import com.ririv.infinity.agentviewport.AgentViewportHeaderUi
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentViewportWindowColors
import com.ririv.infinity.agentviewport.AgentViewportHeaderBubbleColors
import com.ririv.infinity.guibridge.WaylandEventListener
import com.ririv.infinity.guibridge.WaylandPointerButton
import com.ririv.infinity.guibridge.WaylandPointerEvent
import com.ririv.infinity.guibridge.WaylandSurfaceView
import com.ririv.infinity.guibridge.WaylandTouchEvent
import com.ririv.infinity.guibridge.WaylandTouchMode
import com.ririv.infinity.ui.theme.AppTheme
import com.ririv.infinity.ui.theme.AppThemeTokens
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class WaylandInputModeTest {
    @Test
    fun switchesTheLiveSurfaceAndKeepsTheModeWhenTheSurfaceReopens() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-wayland-input-${UUID.randomUUID()}"
        val disk = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            val preferences = WaylandInputPreferences(disk)
            val rpc = WaylandInputRpc(preferences)
            assertEquals(WaylandTouchMode.SIMULATED_TOUCHSCREEN, preferences.read())
            val viewport = AgentViewportViewModel()
            val thread = AgentViewportThreadId("wayland-input-test")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        AppTheme {
                            val colors = AppThemeTokens.colors
                            AgentViewportContainer(
                                viewModel = viewport,
                                viewportHeader = remember { AgentViewportHeaderUi() },
                                colors = AgentViewportWindowColors(
                                    colors.background,
                                    colors.foreground,
                                    AgentViewportHeaderBubbleColors(colors.background, colors.foreground),
                                    androidNavigationSurface = colors.androidViewportNavigation,
                                ),
                                waylandTouchMode = preferences.mode,
                                agentScreen = {},
                            )
                        }
                    }
                    viewport.openWayland(thread)
                }
                val original = scenario.waitForInput("模拟触屏") {
                    it.pointers.any { event -> event is WaylandPointerEvent.Button }
                }
                setMode(rpc, "directTouch")
                val sameSurface = scenario.waitForInput("直接触摸") {
                    it.touches.any { event -> event is WaylandTouchEvent.Down }
                }
                assertSame(original, sameSurface)

                setMode(rpc, "trackpad")
                assertSame(original, scenario.waitForInput("触控板", twoFingers = true, accepts = ::hasRightClick))
                scenario.onActivity { assertTrue(viewport.removeThread(thread)) }
                withTimeout(10_000) {
                    while (scenario.hasPreview()) delay(40)
                }
                scenario.onActivity { viewport.openWayland(AgentViewportThreadId("wayland-input-reopened")) }
                scenario.waitForInput("重开副屏", twoFingers = true, accepts = ::hasRightClick)
            }
            val reopenedPreferences = WaylandInputPreferences(context.getSharedPreferences(name, Context.MODE_PRIVATE))
            assertEquals(WaylandTouchMode.TRACKPAD, reopenedPreferences.read())
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    private suspend fun setMode(rpc: WaylandInputRpc, mode: String) {
        val params = JSONObject().put("action", "set").put("mode", mode)
        val reply = requireNotNull(rpc.handle("i-platform/wayland/inputMode", params, 1))
        assertEquals(mode, JSONObject(reply).getJSONObject("result").getString("mode"))
    }

    private data class Input(
        val pointers: List<WaylandPointerEvent>,
        val touches: List<WaylandTouchEvent>,
    )

    private fun hasRightClick(input: Input): Boolean = input.pointers.any {
        it is WaylandPointerEvent.Button && it.button == WaylandPointerButton.SECONDARY
    }

    private suspend fun ActivityScenario<MainActivity>.waitForInput(
        phase: String,
        twoFingers: Boolean = false,
        accepts: (Input) -> Boolean,
    ): WaylandSurfaceView = withTimeoutOrNull(12_000) {
        var matched: WaylandSurfaceView? = null
        while (matched == null) {
            onActivity {
                val surface = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull {
                    it.findView<WaylandSurfaceView> { view -> view is WaylandSurfaceView }
                }
                if (surface != null && surface.width > 0 && surface.height > 0 &&
                    surface.holder.surface.isValid && accepts(surface.sampleTap(twoFingers))
                ) matched = surface
            }
            if (matched == null) delay(50)
        }
        requireNotNull(matched)
    } ?: error("没有观察到 ${phase} 的预期 Wayland 输入")

    private fun ActivityScenario<MainActivity>.hasPreview(): Boolean {
        var found = false
        onActivity { activity ->
            found = activity.window.decorView.findView<View> {
                it.javaClass.simpleName == "VirtualDisplayPreviewView"
            } != null
        }
        return found
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : View> View.findView(matches: (View) -> Boolean): T? {
        if (matches(this)) return this as T
        if (this !is ViewGroup) return null
        for (index in 0 until childCount) getChildAt(index).findView<T>(matches)?.let { return it }
        return null
    }

    private fun WaylandSurfaceView.sampleTap(twoFingers: Boolean): Input {
        val original = requireNotNull(eventListener)
        val pointer = mutableListOf<WaylandPointerEvent>()
        val touch = mutableListOf<WaylandTouchEvent>()
        eventListener = object : WaylandEventListener by original {
            override fun onPointerEvent(event: WaylandPointerEvent) { pointer += event }
            override fun onTouchEvent(event: WaylandTouchEvent) { touch += event }
        }
        val downTime = SystemClock.uptimeMillis() - 60
        fun sample(action: Int, count: Int, offset: Long) {
            val properties = Array(count) { index -> MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coords = Array(count) { index -> MotionEvent.PointerCoords().apply {
                x = width / 3f + index * 30
                y = height / 3f
                pressure = 1f
                size = 1f
            } }
            val event = MotionEvent.obtain(
                downTime, downTime + offset, action, count, properties, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            try { onTouchEvent(event) } finally { event.recycle() }
        }
        try {
            sample(MotionEvent.ACTION_DOWN, 1, 0)
            if (twoFingers) {
                val index = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                sample(MotionEvent.ACTION_POINTER_DOWN or index, 2, 10)
                sample(MotionEvent.ACTION_POINTER_UP or index, 2, 20)
            }
            sample(MotionEvent.ACTION_UP, 1, 30)
            return Input(pointer, touch)
        } finally {
            eventListener = original
        }
    }
}
