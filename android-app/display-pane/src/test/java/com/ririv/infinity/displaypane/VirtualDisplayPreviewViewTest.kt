package com.ririv.infinity.displaypane

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowInsetsAnimation
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ririv.infinity.guibridge.WaylandEventListener
import com.ririv.infinity.guibridge.WaylandKeyboardRequest
import com.ririv.infinity.guibridge.WaylandPointerButtonState
import com.ririv.infinity.guibridge.WaylandPointerEvent
import com.ririv.infinity.guibridge.WaylandSurfaceView
import com.ririv.infinity.guibridge.WaylandTouchEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** 离线验证输入接线；不将输入连接单测当成真实系统键盘或 GPU 验收。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36])
class VirtualDisplayPreviewViewTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun onlyTheFocusedPageEditorReportsContentKeyboardOwnership() {
        var editable = false
        val events = mutableListOf<Boolean>()
        val content = object : View(context) {
            override fun onCheckIsTextEditor() = editable
            override fun onTouchEvent(event: MotionEvent) = true
        }
        val preview = VirtualDisplayPreviewView(context, events::add) { content }
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup().windowFocusChanged(true)
        val activity = controller.get()
        val address = EditText(context)
        activity.setContentView(FrameLayout(context).apply { addView(preview); addView(address) })
        fun tap() {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, 10f, 20f, 0)
                try { preview.onTouchEvent(event) } finally { event.recycle() }
            }
        }
        tap()
        assertEquals(false, events.last())
        editable = true
        tap()
        assertEquals(true, events.last())
        controller.windowFocusChanged(false)
        assertEquals(false, events.last())
        preview.onEditorFocusChanged()
        assertEquals(false, events.last())
        assertTrue(address.requestFocus())
        assertEquals(false, events.last())
        preview.onEditorFocusChanged()
        assertEquals(false, events.last())
        activity.finish()
    }

    @Test @Config(sdk = [36])
    fun typedKeyboardInsetsAreForwardedOnlyForThePageEditorWindow() {
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup().windowFocusChanged(true)
        val activity = controller.get()
        val content = object : View(activity) { override fun onCheckIsTextEditor() = true }
        val keyboardInsets = mutableListOf<Int>()
        val preview = VirtualDisplayPreviewView(activity, onImeInset = keyboardInsets::add) { content }
        val address = EditText(activity)
        activity.setContentView(FrameLayout(activity).apply { addView(preview); addView(address) })
        preview.requestFocus()
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300)).build()
        ViewCompat.dispatchApplyWindowInsets(preview, insets)
        assertEquals(300, keyboardInsets.last())
        controller.windowFocusChanged(false)
        assertEquals(0, keyboardInsets.last())
        ViewCompat.dispatchApplyWindowInsets(preview, insets)
        assertEquals(0, keyboardInsets.last())
        controller.windowFocusChanged(true)
        assertEquals(300, keyboardInsets.last())
        address.requestFocus()
        assertEquals(0, keyboardInsets.last())
        controller.pause().stop().destroy()
    }

    @Test @Config(sdk = [36])
    fun animationTargetDoesNotJumpAheadOfTheAnimatedKeyboardInsets() {
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup().windowFocusChanged(true)
        val activity = controller.get()
        val content = object : View(activity) { override fun onCheckIsTextEditor() = true }
        val keyboardInsets = mutableListOf<Int>()
        val preview = VirtualDisplayPreviewView(activity, onImeInset = keyboardInsets::add) { content }
        activity.setContentView(preview)
        preview.requestFocus()
        fun insets(bottom: Int) = requireNotNull(WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom)).build().toWindowInsets())
        preview.dispatchApplyWindowInsets(insets(0))
        val animation = WindowInsetsAnimation(WindowInsetsCompat.Type.ime(), null, 250)
        preview.dispatchWindowInsetsAnimationPrepare(animation)
        preview.dispatchApplyWindowInsets(insets(300))
        assertEquals(0, keyboardInsets.last())
        for (bottom in listOf(50, 150, 300)) {
            preview.dispatchWindowInsetsAnimationProgress(insets(bottom), listOf(animation))
            assertEquals(bottom, keyboardInsets.last())
        }
        preview.dispatchWindowInsetsAnimationEnd(animation)
        assertEquals(300, keyboardInsets.last())
        controller.pause().stop().destroy()
    }

    @Test fun webEditorWaitsForAsynchronousFocusAndStillRequiresPreviewFocus() {
        var editable = false
        val content = object : View(context) {
            override fun onCheckIsTextEditor() = editable
        }
        val preview = VirtualDisplayPreviewView(
            context, editorFocusTiming = PreviewEditorFocusTiming.AFTER_WEB_RENDERER,
        ) { content }
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup().windowFocusChanged(true)
        val activity = controller.get()
        val chat = EditText(context)
        activity.setContentView(FrameLayout(context).apply {
            addView(preview)
            addView(chat)
        })
        val ime = shadowOf(context.getSystemService(InputMethodManager::class.java))
        fun tap() {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, 10f, 20f, 0)
                try { preview.onTouchEvent(event) } finally { event.recycle() }
            }
        }
        tap()
        shadowOf(Looper.getMainLooper()).idleFor(32, TimeUnit.MILLISECONDS)
        assertFalse(ime.isSoftInputVisible)
        editable = true
        shadowOf(Looper.getMainLooper()).idleFor(32, TimeUnit.MILLISECONDS)
        assertTrue(ime.isSoftInputVisible)

        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(null, 0)
        tap()
        assertTrue(chat.requestFocus())
        shadowOf(Looper.getMainLooper()).idleFor(32, TimeUnit.MILLISECONDS)
        assertFalse(ime.isSoftInputVisible)
        controller.pause().stop().destroy()
    }

    @Test fun releasingAnEditorTouchRequestsTheHostKeyboardButPlainContentDoesNot() {
        var editable = false
        val content = object : View(context) {
            override fun onCheckIsTextEditor(): Boolean = editable
            override fun onTouchEvent(event: MotionEvent): Boolean = true
        }
        val preview = VirtualDisplayPreviewView(context) { content }
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup().windowFocusChanged(true)
        controller.get().setContentView(preview)
        val ime = shadowOf(context.getSystemService(InputMethodManager::class.java))
        fun tap() {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, 10f, 20f, 0)
                try { assertTrue(preview.onTouchEvent(event)) } finally { event.recycle() }
            }
        }
        tap()
        assertFalse(ime.isSoftInputVisible)
        editable = true
        tap()
        assertTrue(ime.isSoftInputVisible)
        controller.pause().stop().destroy()
    }

    @Test fun waylandClickLeavesKeyboardVisibilityToTheClientEditor() {
        var editable = true
        val content = object : View(context) {
            override fun onCheckIsTextEditor(): Boolean = editable
            override fun onTouchEvent(event: MotionEvent): Boolean = true
        }
        val preview = VirtualDisplayPreviewView(
            context, editorFocusTiming = PreviewEditorFocusTiming.CLIENT_REQUEST,
        ) { content }
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup().windowFocusChanged(true)
        controller.get().setContentView(preview)
        val ime = shadowOf(context.getSystemService(InputMethodManager::class.java))

        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 0, action, 10f, 20f, 0)
            try { assertTrue(preview.onTouchEvent(event)) } finally { event.recycle() }
        }
        assertFalse(ime.isSoftInputVisible)

        preview.onClientKeyboardRequest(WaylandKeyboardRequest.SHOW)
        assertTrue(ime.isSoftInputVisible)
        editable = false
        preview.onClientKeyboardRequest(WaylandKeyboardRequest.HIDE)
        assertFalse(ime.isSoftInputVisible)
        controller.pause().stop().destroy()
    }

    @Test fun twoQuickWaylandTapsSendTwoCompleteClicks() {
        val view = WaylandSurfaceView(context)
        val input = WaylandInputEvents().also { view.eventListener = it }
        fun tap(downTime: Long) {
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 80f, 160f, 0)
            val up = MotionEvent.obtain(downTime, downTime + 25, MotionEvent.ACTION_UP, 80f, 160f, 0)
            try {
                assertTrue(view.onTouchEvent(down))
                assertTrue(view.onTouchEvent(up))
            } finally {
                down.recycle()
                up.recycle()
            }
        }

        tap(1000)
        tap(1130)

        val states = input.pointerEvents.filterIsInstance<WaylandPointerEvent.Button>().map { it.state }
        assertEquals(
            listOf(WaylandPointerButtonState.PRESSED, WaylandPointerButtonState.RELEASED).let { it + it },
            states,
        )
    }

    @Test fun finishingWaylandCompositionCommitsOnlyTheComposingRange() {
        val view = WaylandSurfaceView(context)
        val input = WaylandInputEvents().also { view.eventListener = it }
        view.applyTextInputState("existing", 8, 8, 0, 0, 0, 0)
        val connection = requireNotNull(view.onCreateInputConnection(EditorInfo()))

        connection.finishComposingText()
        assertTrue(input.commits.isEmpty())

        connection.setComposingText("新", 1)
        connection.finishComposingText()
        assertEquals(listOf("新"), input.commits)
    }

    private class WaylandInputEvents : WaylandEventListener {
        val pointerEvents = mutableListOf<WaylandPointerEvent>()
        val commits = mutableListOf<String>()
        override fun onSurfaceCreated(surface: Surface) = Unit
        override fun onSurfaceChanged(surface: Surface, format: Int, width: Int, height: Int) = Unit
        override fun onSurfaceDestroyed() = Unit
        override fun onPointerEvent(event: WaylandPointerEvent) { pointerEvents.add(event) }
        override fun onTouchEvent(event: WaylandTouchEvent) = Unit
        override fun onKeyEvent(keyCode: Int, action: Int) = Unit
        override fun onCommitText(text: String) { commits.add(text) }
        override fun onSetComposingText(text: String, cursorBegin: Int, cursorEnd: Int) = Unit
        override fun onFinishComposingText() = Unit
        override fun onRequestPrimarySelectionText() = Unit
    }

    @Test fun nestedEditorReceivesTheInputConnectionInsteadOfItsContainer() {
        val root = FrameLayout(context)
        val editor = EditText(context)
        root.addView(editor)
        assertTrue(editor.requestFocus())
        val preview = VirtualDisplayPreviewView(context) { root }
        assertTrue(preview.onCheckIsTextEditor())
        val connection = requireNotNull(preview.onCreateInputConnection(EditorInfo()))
        assertTrue(connection.commitText("虚拟屏输入", 1))
        assertEquals("虚拟屏输入", editor.text.toString())
        connection.closeConnection()
    }

    @Test fun changingEditorDoesNotKeepThePreviousConnectionTarget() {
        val root = FrameLayout(context)
        val first = EditText(context)
        val second = EditText(context)
        root.addView(first)
        root.addView(second)
        val preview = VirtualDisplayPreviewView(context) { root }
        assertTrue(first.requestFocus())
        requireNotNull(preview.onCreateInputConnection(EditorInfo())).commitText("first", 1)
        assertTrue(second.requestFocus())
        requireNotNull(preview.onCreateInputConnection(EditorInfo())).commitText("second", 1)
        assertEquals("first", first.text.toString())
        assertEquals("second", second.text.toString())
    }

    @Test fun nonEditorAndNotYetCreatedContentDoNotInventAnInputConnection() {
        for (content in listOf(null, FrameLayout(context))) {
            val preview = VirtualDisplayPreviewView(context) { content }
            assertFalse(preview.onCheckIsTextEditor())
            assertNull(preview.onCreateInputConnection(EditorInfo()))
        }
    }

    @Test fun inputProxyIsLimitedToItsContentWhileThePreviewIsFocused() {
        val root = FrameLayout(context)
        val editor = EditText(context)
        root.addView(editor)
        val preview = VirtualDisplayPreviewView(context) { root }
        val main = FrameLayout(context)
        val chat = EditText(context)
        main.addView(preview)
        main.addView(chat)
        assertTrue(preview.requestFocus())
        assertTrue(preview.checkInputConnectionProxy(root))
        assertTrue(preview.checkInputConnectionProxy(editor))
        assertFalse(preview.checkInputConnectionProxy(EditText(context)))
        assertTrue(chat.requestFocus())
        assertFalse(preview.hasFocus())
        assertFalse(preview.checkInputConnectionProxy(editor))
    }

    @Test fun userTouchHoverWheelAndKeysReachTheExistingContentView() {
        val events = mutableListOf<String>()
        val content = object : View(context) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                events += "touch:${event.actionMasked}"
                return true
            }
            override fun onGenericMotionEvent(event: MotionEvent): Boolean {
                events += "generic:${event.actionMasked}"
                return true
            }
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                events += "key:${event.action}"
                return true
            }
        }
        val preview = VirtualDisplayPreviewView(context) { content }
        fun motion(action: Int, dispatch: (MotionEvent) -> Boolean) {
            val event = MotionEvent.obtain(0, 0, action, 10f, 20f, 0)
            try { assertTrue(dispatch(event)) } finally { event.recycle() }
        }
        motion(MotionEvent.ACTION_DOWN, preview::onTouchEvent)
        motion(MotionEvent.ACTION_UP, preview::onTouchEvent)
        motion(MotionEvent.ACTION_HOVER_MOVE, preview::onHoverEvent)
        motion(MotionEvent.ACTION_SCROLL, preview::onGenericMotionEvent)
        assertTrue(preview.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)))
        assertEquals(listOf("touch:0", "touch:1", "generic:7", "generic:8", "key:0"), events)
    }

    @Test fun systemBackIsNotForwardedToTheOffscreenWindow() {
        val preview = VirtualDisplayPreviewView(context) {
            object : View(context) {
                override fun dispatchKeyEvent(event: KeyEvent) =
                    error("系统返回不能交给离屏内容")
            }
        }
        assertFalse(preview.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
        assertFalse(preview.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)))
    }

    @Test fun embeddedContextUsesTheHostImeWithoutReplacingOtherServices() {
        val ime = context.getSystemService(InputMethodManager::class.java)
        val embedded = VirtualDisplayInputContext(context, ime)
        assertSame(ime, embedded.getSystemService(Context.INPUT_METHOD_SERVICE))
        assertSame(ime, embedded.getSystemService(InputMethodManager::class.java))
        assertSame(context.getSystemService(Context.DISPLAY_SERVICE), embedded.getSystemService(Context.DISPLAY_SERVICE))
        val display = context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0)
        assertSame(ime, embedded.createDisplayContext(display).getSystemService(InputMethodManager::class.java))
        assertSame(ime, embedded.createConfigurationContext(Configuration()).getSystemService(InputMethodManager::class.java))
        if (Build.VERSION.SDK_INT >= 30) {
            val window = embedded.createDisplayContext(display).createWindowContext(
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null,
            )
            assertSame(ime, window.getSystemService(InputMethodManager::class.java))
        }
        if (Build.VERSION.SDK_INT >= 31) {
            assertSame(ime, embedded.createWindowContext(display,
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                .getSystemService(InputMethodManager::class.java))
        }
    }
}
