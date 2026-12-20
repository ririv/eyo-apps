package com.ririv.infinity.displaypane

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HostedImeInsetsTest {
    @Test fun mainWindowMetricsAreConvertedWithoutResizingOrLeavingAClosedKeyboardInset() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val root = FrameLayout(controller.get())
        controller.get().setContentView(root)
        root.layout(0, 0, 400, 744)
        val relay = HostedImeInsets(52)
        relay.bind(root) { 800 }
        relay.update(300)
        assertEquals(408, ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder().build())
            .getInsets(WindowInsetsCompat.Type.ime()).bottom)
        assertEquals(744, root.height)
        relay.update(0)
        assertEquals(0, ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder().build())
            .getInsets(WindowInsetsCompat.Type.ime()).bottom)
        relay.clear()
        controller.pause().stop().destroy()
    }
    @Test fun virtualWindowUsesLocalOcclusionWithoutMainWindowGeometry() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val root = FrameLayout(controller.get())
        controller.get().setContentView(root)
        root.layout(0, 0, 400, 800)
        val relay = HostedImeInsets(52)
        relay.bind(root)
        relay.update(300)
        val received = ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder().build())
            .getInsets(WindowInsetsCompat.Type.ime()).bottom
        assertEquals(352, received)
        relay.update(0)
        assertEquals(0, ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder().build())
            .getInsets(WindowInsetsCompat.Type.ime()).bottom)
        relay.clear()
        controller.pause().stop().destroy()
    }

    @Test fun pendingRevealCannotRunAfterNativeFocusOrContentDisposal() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val root = FrameLayout(controller.get())
        controller.get().setContentView(root)
        val pending = mutableListOf<() -> Boolean>()
        val relay = HostedImeInsets(52, pending::add)
        relay.bind(root)
        relay.update(300)
        assertTrue(pending.last().invoke())
        relay.update(0)
        assertFalse(pending.last().invoke())
        relay.update(300)
        assertTrue(pending.last().invoke())
        relay.clear()
        assertFalse(pending.last().invoke())
        controller.pause().stop().destroy()
    }

    @Test fun keyboardOnlyChangesInsetsAndKeepsTheCanvasSize() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val root = FrameLayout(activity)
        val child = View(activity)
        root.addView(child, FrameLayout.LayoutParams(-1, -1))
        activity.setContentView(root)
        var received: WindowInsetsCompat? = null
        ViewCompat.setOnApplyWindowInsetsListener(child) { _, value -> value.also { received = it } }
        val relay = HostedImeInsets(bottomOverlayPx = 52)
        relay.bind(root)
        root.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 400, 800)
        for (bottom in listOf(100, 240, 320, 0)) {
            relay.update(bottom)
            assertEquals(if (bottom > 0) bottom + 52 else 0,
                requireNotNull(received).getInsets(WindowInsetsCompat.Type.ime()).bottom)
            assertEquals(bottom > 0, requireNotNull(received).isVisible(WindowInsetsCompat.Type.ime()))
            assertEquals(800, child.height)
            assertEquals(400, child.width)
        }
        relay.clear()
        controller.pause().stop().destroy()
    }

    @Test fun presentationInsetsCannotOverwriteTheHostedKeyboardAndHandledSafeAreasAreZero() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val relay = HostedImeInsets(52)
        relay.bind(root)
        relay.update(300)
        val ownWindow = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 24, 0, 20))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE).build()
        val result = ViewCompat.dispatchApplyWindowInsets(root, ownWindow)
        assertEquals(352, result.getInsets(WindowInsetsCompat.Type.ime()).bottom)
        assertEquals(Insets.NONE, result.getInsets(WindowInsetsCompat.Type.systemBars()))
        relay.update(0)
        assertEquals(0, ViewCompat.dispatchApplyWindowInsets(root, ownWindow)
            .getInsets(WindowInsetsCompat.Type.ime()).bottom)
        relay.clear()
        controller.pause().stop().destroy()
    }
}
