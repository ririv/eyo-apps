package com.ririv.infinity.agentpointer

import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PassiveOverlayLifecycleTest {
    @Test
    fun windowOwnersOutliveRepliesWhilePointerRemainsAttached() {
        val overlay = PrimaryScreenPassiveOverlay(RuntimeEnvironment.getApplication())
        val pointer = View(overlay.windowContext)
        val replies = View(overlay.windowContext)

        overlay.attachPointer(pointer)
        val root = pointer.rootView
        val owner = requireNotNull(root.findViewTreeLifecycleOwner())
        assertSame(owner, root.findViewTreeSavedStateRegistryOwner())
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)

        overlay.attachReplies(replies, 200, 120)
        assertSame(owner, replies.findViewTreeLifecycleOwner())
        overlay.detachReplies(replies)
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)

        overlay.attachReplies(replies, 200, 120)
        assertSame(owner, replies.findViewTreeLifecycleOwner())
        overlay.detachPointer(pointer)
        overlay.detachReplies(replies)
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
    }
}
