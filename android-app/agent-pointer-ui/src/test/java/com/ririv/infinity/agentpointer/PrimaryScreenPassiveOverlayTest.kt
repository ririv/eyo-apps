package com.ririv.infinity.agentpointer

import android.hardware.input.InputManager
import android.view.View
import android.view.WindowManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrimaryScreenPassiveOverlayTest {
    @Test
    fun replyAndPointerUseOneTouchThroughWindowAndHideIndependently() {
        val overlay = PrimaryScreenPassiveOverlay(RuntimeEnvironment.getApplication())
        val reply = View(overlay.windowContext)
        val pointer = View(overlay.windowContext)
        overlay.attachReplies(reply, 200, 120)
        overlay.attachPointer(pointer)
        val root = reply.rootView
        assertSame(root, pointer.rootView)
        val params = root.layoutParams as WindowManager.LayoutParams
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, params.type)
        assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertEquals(View.INVISIBLE, root.visibility)

        overlay.showReplies(reply, true)
        val maxAlpha = overlay.windowContext.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
        assertEquals(primaryScreenPassiveAlpha(maxAlpha), params.alpha, 0f)
        overlay.showPointer(pointer, true)
        overlay.showReplies(reply, false)
        assertEquals(View.INVISIBLE, reply.visibility)
        assertEquals(View.VISIBLE, root.visibility)
        overlay.showPointer(pointer, false)
        assertEquals(View.INVISIBLE, root.visibility)

        overlay.showReplies(reply, true)
        overlay.detachPointer(pointer)
        assertSame(root, reply.rootView)
        overlay.showReplies(reply, false)
        overlay.detachReplies(reply)
        assertNull(reply.parent)
        assertNull(pointer.parent)
        assertNull(root.parent)
    }

    @Test
    fun closingTheAssistantDoesNotRemoveAnActivePointer() {
        val overlay = PrimaryScreenPassiveOverlay(RuntimeEnvironment.getApplication())
        val pointer = View(overlay.windowContext)
        val reply = View(overlay.windowContext)
        overlay.attachPointer(pointer)
        overlay.showPointer(pointer, true)
        val root = pointer.rootView
        overlay.attachReplies(reply, 200, 120)
        assertSame(root, reply.rootView)

        overlay.detachReplies(reply)
        assertSame(root, pointer.rootView)
        assertEquals(View.VISIBLE, root.visibility)
        overlay.detachPointer(pointer)
        assertNull(root.parent)
    }

    @Test
    fun guidanceSharesTheWindowAndDetachesWithoutHidingReplies() {
        val overlay = PrimaryScreenPassiveOverlay(RuntimeEnvironment.getApplication())
        val reply = View(overlay.windowContext)
        val guidance = View(overlay.windowContext)
        overlay.attachReplies(reply, 200, 120)
        overlay.attachGuidance(guidance)
        val root = reply.rootView
        assertSame(root, guidance.rootView)
        assertEquals(View.INVISIBLE, root.visibility)

        overlay.showGuidance(guidance)
        assertEquals(View.VISIBLE, root.visibility)
        overlay.showReplies(reply, true)
        overlay.detachGuidance(guidance)
        assertNull(guidance.parent)
        assertEquals(View.VISIBLE, root.visibility)
        overlay.detachReplies(reply)
        assertNull(root.parent)
    }

}
