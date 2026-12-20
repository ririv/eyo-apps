package com.ririv.infinity.webui

import android.content.Context
import android.graphics.Rect
import android.view.ActionMode
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.MainActivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextSelectionToolbarTest {
    @Test
    fun floatingToolbarCopiesTheUpdatedSelectionAndReportsDismissal() = withAnchor { anchor ->
        val copied = mutableListOf<String>()
        val dismissals = mutableListOf<String>()
        val toolbar = TextSelectionToolbar(copyText = { _, text -> copied += text }) { id, result ->
            assertEquals(TextSelectionToolbar.Result.DISMISSED, result)
            dismissals += id
        }
        try {
            toolbar.handle(anchor, show(anchor, "selection", "最初选区"))
            val mode = checkNotNull(anchor.mode)
            assertEquals(ActionMode.TYPE_FLOATING, mode.type)
            assertEquals(anchor.context.getString(android.R.string.copy), mode.menu.findItem(android.R.id.copy).title)
            assertEquals(null, mode.menu.findItem(TextSelectionToolbar.QUOTE_ACTION))
            assertEquals(Rect(20, 24, 80, 56), anchor.contentRect())

            toolbar.handle(anchor, show(anchor, "selection", "更新后的局部文字", left = 16))
            assertSame(mode, anchor.mode)
            assertEquals(Rect(32, 24, 80, 56), anchor.contentRect())
            assertTrue(mode.menu.performIdentifierAction(android.R.id.copy, 0))
            assertEquals(listOf("更新后的局部文字"), copied)
            assertEquals(listOf("selection"), dismissals)
        } finally {
            toolbar.clear()
        }
    }

    @Test
    fun hidingAnOldToolbarDoesNotDismissTheNewSelection() = withAnchor { anchor ->
        val dismissals = mutableListOf<String>()
        val toolbar = TextSelectionToolbar { id, _ -> dismissals += id }
        try {
            toolbar.handle(anchor, show(anchor, "drag-start", "拖动前"))
            val first = checkNotNull(anchor.mode)
            toolbar.handle(anchor, hide("drag-start"))
            assertTrue(dismissals.isEmpty())

            toolbar.handle(anchor, show(anchor, "drag-end", "拖动后"))
            val second = checkNotNull(anchor.mode)
            assertNotSame(first, second)
            toolbar.handle(anchor, hide("drag-start"))
            assertTrue(dismissals.isEmpty())
            second.finish()
            assertEquals(listOf("drag-end"), dismissals)
        } finally {
            toolbar.clear()
        }
    }

    @Test
    fun floatingToolbarReturnsQuoteWithoutCopying() = withAnchor { anchor ->
        val results = mutableListOf<Pair<String, TextSelectionToolbar.Result>>()
        val toolbar = TextSelectionToolbar(copyText = { _, _ -> error("引用不能写入剪贴板") }) { id, result ->
            results += id to result
        }
        try {
            toolbar.handle(anchor, show(anchor, "agent", "只引用选区", quoteLabel = "引用到输入栏"))
            val mode = checkNotNull(anchor.mode)
            assertEquals("引用到输入栏", mode.menu.findItem(TextSelectionToolbar.QUOTE_ACTION).title)
            assertTrue(mode.menu.performIdentifierAction(TextSelectionToolbar.QUOTE_ACTION, 0))
            assertEquals(listOf("agent" to TextSelectionToolbar.Result.QUOTE), results)
        } finally {
            toolbar.clear()
        }
    }

    private fun withAnchor(run: (RecordingWebView) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var anchor: RecordingWebView
            scenario.onActivity { activity ->
                anchor = RecordingWebView(activity)
                activity.addContentView(anchor, FrameLayout.LayoutParams(280, 240, Gravity.CENTER))
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                try {
                    assertEquals(280, anchor.width)
                    run(anchor)
                } finally {
                    (anchor.parent as ViewGroup).removeView(anchor)
                    anchor.destroy()
                }
            }
        }
    }

    private fun show(anchor: WebView, id: String, text: String, left: Int = 10, quoteLabel: String? = null) = JSONObject()
        .put("action", "show")
        .put("selectionId", id)
        .put("text", text)
        .put("quoteLabel", quoteLabel ?: JSONObject.NULL)
        .put("viewportWidth", anchor.width / 2.0)
        .put("bounds", JSONObject().put("left", left).put("top", 12).put("right", 40).put("bottom", 28))

    private fun hide(id: String) = JSONObject().put("action", "hide").put("selectionId", id)

    private class RecordingWebView(context: Context) : WebView(context) {
        var mode: ActionMode? = null
        private var contentCallback: ActionMode.Callback2? = null

        override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
            contentCallback = callback as ActionMode.Callback2
            return super.startActionMode(callback, type).also { mode = it }
        }

        fun contentRect() = Rect().also { rect ->
            checkNotNull(contentCallback).onGetContentRect(checkNotNull(mode), this, rect)
        }
    }
}
