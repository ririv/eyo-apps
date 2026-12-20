package com.ririv.infinity.displaypane

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrowserWindowAttachmentTest {
    @Test fun minimizingAndReplacingAWindowKeepsTheSameContent() {
        val first = Robolectric.buildActivity(Activity::class.java).setup()
        val original = first.get()
        val application = original.applicationContext
        var creations = 0
        val page = BrowserWindowAttachment(original) { context ->
            creations++
            View(context)
        }
        val content = page.content
        val firstSlot = FrameLayout(original)
        val staleBinding = page.attach(original, firstSlot)
        assertSame(original, page.windowContext.baseContext)
        assertSame(content, firstSlot.getChildAt(0))

        staleBinding.close()
        first.pause().stop().destroy()
        assertNull(content.parent)
        assertSame(application, page.windowContext.baseContext)

        val second = Robolectric.buildActivity(Activity::class.java).setup()
        val replacement = second.get()
        val secondSlot = FrameLayout(replacement)
        page.attach(replacement, secondSlot)
        staleBinding.close()
        assertEquals(1, creations)
        assertSame(content, secondSlot.getChildAt(0))
        assertSame(replacement, page.windowContext.baseContext)

        page.close()
        assertNull(content.parent)
        assertSame(application, page.windowContext.baseContext)
        second.pause().stop().destroy()
    }
}
