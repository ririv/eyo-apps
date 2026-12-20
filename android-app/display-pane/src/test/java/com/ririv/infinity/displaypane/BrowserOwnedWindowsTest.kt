package com.ririv.infinity.displaypane

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Display
import android.view.MotionEvent
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.TextView
import com.ririv.infinity.browserdriver.NativeWindowObservation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrowserOwnedWindowsTest {
    private class Root(context: Context, private val screen: Display) : FrameLayout(context) {
        var attached = true
        var focused = true
        val touches = mutableListOf<Triple<Int, Float, Float>>()
        override fun isAttachedToWindow() = attached
        override fun hasWindowFocus() = focused
        override fun getDisplay() = screen
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            touches += Triple(event.actionMasked, event.x, event.y)
            return true
        }
    }

    @Test fun contextSeparatesContentResourcesAndNativeWindowOwnership() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val owner = Any()
        val manager = activity.getSystemService(WindowManager::class.java)
        val ime = activity.getSystemService(InputMethodManager::class.java)
        val context = VirtualDisplayContentContext(activity, manager, ime, owner)
        assertSame(manager, context.getSystemService(Context.WINDOW_SERVICE))
        assertSame(ime, context.getSystemService(Context.INPUT_METHOD_SERVICE))
        assertTrue(VirtualDisplayContentContext.owns(ContextWrapper(context), owner))
        assertFalse(VirtualDisplayContentContext.owns(context, Any()))
        assertFalse(VirtualDisplayContentContext.owns(activity, owner))
        val configured = context.createConfigurationContext(activity.resources.configuration)
        assertSame(manager, configured.getSystemService(Context.WINDOW_SERVICE))
        assertTrue(VirtualDisplayContentContext.owns(configured, owner))
        controller.pause().stop().destroy()
    }

    @Test fun observationIsOwnerScopedAndClosedWindowIdentitiesCannotBeUsed() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val owner = Any()
        val manager = activity.getSystemService(WindowManager::class.java)
        fun root(identity: Any) = Root(VirtualDisplayContentContext(activity, manager,
            activity.getSystemService(InputMethodManager::class.java), identity),
            activity.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)).apply {
            layoutParams = WindowManager.LayoutParams(WindowManager.LayoutParams.TYPE_APPLICATION)
            layout(0, 0, 200, 100)
            addView(TextView(context).apply { text = "选项 A" })
        }
        val owned = root(owner)
        val other = root(Any())
        val windows = BrowserOwnedWindows(owner) { listOf(owned, other) }
        fun observed() = (windows.observe() as NativeWindowObservation.Available).windows
        val info = observed().single()
        assertEquals(listOf("选项 A"), info.text)
        assertEquals(info.windowId, observed().single().windowId)
        windows.tap(info.windowId, 1.0, 0.5)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), owned.touches.map { it.first })
        assertEquals(199f, owned.touches.last().second)
        assertEquals(49.5f, owned.touches.last().third)
        assertTrue(other.touches.isEmpty())
        owned.focused = false
        assertThrows(IllegalStateException::class.java) { windows.tap(info.windowId, 0.5, 0.5) }
        owned.attached = false
        assertTrue(observed().isEmpty())
        assertThrows(IllegalStateException::class.java) { windows.capture(info.windowId) }
        windows.close()
        assertThrows(IllegalStateException::class.java) { windows.observe() }
        controller.pause().stop().destroy()
    }

    @Test @Config(sdk = [28]) fun oldSystemReportsObservationAsUnsupported() {
        val windows = BrowserOwnedWindows(Any()) { error("旧系统不能调用窗口枚举") }
        assertTrue(windows.observe() is NativeWindowObservation.Unsupported)
        windows.close()
    }
}
