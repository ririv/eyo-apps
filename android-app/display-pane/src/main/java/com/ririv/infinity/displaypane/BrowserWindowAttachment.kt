package com.ririv.infinity.displaypane

import android.content.Context
import android.content.ContextWrapper
import android.content.MutableContextWrapper
import android.view.View
import android.view.ViewGroup
import androidx.annotation.MainThread
import java.util.Collections
import java.util.IdentityHashMap

/** Owns a browser view independently of the Activity displaying it. */
@MainThread
internal class BrowserWindowAttachment(
    context: Context,
    createContent: (Context) -> View,
) : AutoCloseable {
    private val application = context.applicationContext
    val windowContext = MutableContextWrapper(application)
    val content = createContent(windowContext)

    private sealed interface State {
        data object Detached : State
        data class Attached(val slot: ViewGroup) : State
        data object Closed : State
    }

    private var state: State = State.Detached

    fun ownsContext(context: Context): Boolean {
        var current = context
        val visited = Collections.newSetFromMap(IdentityHashMap<Context, Boolean>())
        while (visited.add(current)) {
            if (current === windowContext) return true
            current = (current as? ContextWrapper)?.baseContext ?: return false
        }
        return false
    }

    fun attach(windowHost: Context, slot: ViewGroup): AutoCloseable {
        check(state == State.Detached) { "浏览器不能重复附着到窗口" }
        val binding = State.Attached(slot)
        windowContext.baseContext = windowHost
        try {
            slot.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } catch (error: Exception) {
            windowContext.baseContext = application
            throw error
        }
        state = binding
        return AutoCloseable { if (state === binding) detach(binding) }
    }

    private fun detach(binding: State.Attached) {
        content.clearFocus()
        binding.slot.removeView(content)
        // 先解除附着，再释放窗口 Context；页面和驱动不由窗口销毁。
        windowContext.baseContext = application
        state = State.Detached
    }

    override fun close() {
        (state as? State.Attached)?.let(::detach)
        state = State.Closed
    }
}
