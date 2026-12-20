package com.ririv.infinity.displaypane

import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.ririv.infinity.agentpointer.AgentPointerView
import com.ririv.infinity.agentpointer.PointerPoint
import java.util.concurrent.atomic.AtomicLong

/** Sibling of the preview texture, never part of the captured display surface. */
internal class PreviewPointerLayer(
    private val preview: View,
    private val output: RetainedDisplayOutput,
) {
    private val main = Handler(Looper.getMainLooper())
    private val presentation = AtomicLong()
    private var current: Any? = null
    private var isCurrentGeometry: () -> Boolean = { false }
    private fun currentLayout() = if (isCurrentGeometry()) output.readyLayout(preview) else null
    private fun contentRect() = currentLayout()?.let {
        RectF(it.left, it.top, it.left + it.width, it.top + it.height)
    }

    private val pointer = AgentPointerView(
        preview.context,
        // 副屏没有独立浮窗，由画笔统一应用圆点与光晕的不透明度。
        fillOpacity = 0.55f,
        project = { point ->
            currentLayout()?.previewPoint(point.x, point.y)?.let { PointerPoint(it.x, it.y) }
        },
        contentClip = ::contentRect,
        onIdle = { current = null; isCurrentGeometry = { false } },
    )

    val view = FrameLayout(preview.context).apply {
        addView(preview, FrameLayout.LayoutParams(-1, -1))
        addView(pointer, FrameLayout.LayoutParams(-1, -1))
        addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) = Unit
            override fun onViewDetachedFromWindow(v: android.view.View) { clear() }
        })
    }

    fun presentationId(): Long = presentation.get()

    fun start(
        id: Any,
        fromX: Float,
        fromY: Float,
        toX: Float = fromX,
        toY: Float = fromY,
        durationMillis: Long = 0L,
        presentationId: Long = presentation.get(),
        isValid: () -> Boolean,
    ) = onMain {
        if (presentationId == presentation.get() && pointer.isAttachedToWindow && pointer.isShown && isValid()) {
            current = id
            isCurrentGeometry = isValid
            pointer.contact(PointerPoint(fromX, fromY), PointerPoint(toX, toY), durationMillis)
        }
    }

    fun move(id: Any, x: Float, y: Float) = onMain {
        if (current === id) pointer.contact(PointerPoint(x, y))
    }

    fun finish(id: Any, pulse: Boolean) = onMain {
        if (current === id) pointer.release(pulse)
    }

    fun cancel(id: Any) = onMain {
        if (current === id) clear()
    }

    fun clear() {
        presentation.incrementAndGet()
        onMain {
            current = null
            isCurrentGeometry = { false }
            pointer.clear()
        }
    }

    private inline fun onMain(crossinline action: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) action() else main.post { action() }
    }
}
