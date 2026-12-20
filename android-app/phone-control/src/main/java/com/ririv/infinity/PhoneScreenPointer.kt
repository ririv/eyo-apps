package com.ririv.infinity

import android.app.KeyguardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import com.ririv.infinity.agentpointer.AgentPointerView
import com.ririv.infinity.agentpointer.PointerPoint
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint

/** Primary-display pointer lifecycle; rendering shares the touch-through reply surface. */
class PhoneScreenPointer(context: Context, private val surface: PrimaryScreenPassiveOverlay) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val origin = IntArray(2)
    private var active: Overlay? = null
    private var closed = false

    private class Overlay(
        var operation: Any,
        val display: Display,
        val geometry: PrimaryScreenGeometry,
        val view: AgentPointerView,
        var stillAuthorized: () -> Boolean,
    )

    fun start(operation: Any, input: AndroidDisplayInput, geometry: PrimaryScreenGeometry, stillAuthorized: () -> Boolean) {
        val from = when (input) {
            is AndroidDisplayInput.Tap -> input.point
            is AndroidDisplayInput.Swipe -> input.from
            is AndroidDisplayInput.Key -> return
        }
        onMain {
            if (closed) return@onMain
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            if (Build.VERSION.SDK_INT < 30 || display == null || !matches(display, geometry) ||
                !Settings.canDrawOverlays(context) || !stillAuthorized()
            ) {
                hide()
                return@onMain
            }
            val to = if (input is AndroidDisplayInput.Swipe) input.to else from
            val duration = if (input is AndroidDisplayInput.Swipe) input.durationMs.toLong() else 0L
            val previous = active
            if (previous != null && previous.geometry == geometry) {
                // 连续输入只更新位置和计时，不拆掉可见窗口再重建。
                previous.operation = operation
                previous.stillAuthorized = stillAuthorized
                previous.view.contact(from.pointerPoint(), to.pointerPoint(), duration)
                return@onMain
            }
            hide()
            try {
                lateinit var view: AgentPointerView
                view = AgentPointerView(
                    surface.windowContext,
                    // 共享窗口设置常态透明度，画笔只负责点击淡出。
                    fillOpacity = 1f,
                    project = { point -> project(view, point) },
                    onIdle = {
                        active?.takeIf { it.view === view }?.operation?.let { expired ->
                            main.post { cancel(expired) }
                        }
                    },
                )
                surface.attachPointer(view)
                active = Overlay(operation, display, geometry, view, stillAuthorized)
                view.contact(from.pointerPoint(), to.pointerPoint(), duration)
                surface.showPointer(view, visible = true)
            } catch (error: Exception) {
                // 显示授权独立于输入授权。浮窗失败不干预已经接收的触摸。
                hide()
                Log.w(TAG, "无法显示 Agent 指针: ${error.javaClass.simpleName}")
            }
        }
    }

    fun finish(operation: Any, pulse: Boolean) = onMain {
        active?.takeIf { it.operation === operation }?.view?.release(pulse)
    }

    fun cancel(operation: Any) = onMain {
        if (active?.operation === operation) hide()
    }

    fun onWindowsRestored() {
        val overlay = active ?: return
        if (!isCurrent(overlay)) {
            hide()
            return
        }
        surface.showPointer(overlay.view, visible = true)
        overlay.view.invalidate()
    }

    /** Temporarily excludes the pointer from capture without resetting its idle deadline. */
    fun hideForCapture() {
        check(Looper.myLooper() === Looper.getMainLooper())
        active?.let { surface.showPointer(it.view, visible = false) }
    }

    fun close() {
        closed = true
        hide()
    }

    private fun hide() {
        check(Looper.myLooper() === Looper.getMainLooper())
        val overlay = active ?: return
        active = null
        overlay.view.clear()
        try { surface.detachPointer(overlay.view) }
        catch (error: IllegalArgumentException) {
            Log.w(TAG, "Agent 指针窗口已被系统移除: ${error.javaClass.simpleName}")
        }
    }

    private fun isCurrent(overlay: Overlay): Boolean =
        matches(overlay.display, overlay.geometry) && overlay.stillAuthorized() && Settings.canDrawOverlays(context)

    private fun project(view: AgentPointerView, point: PointerPoint): PointerPoint? {
        val overlay = active?.takeIf { it.view === view && isCurrent(it) } ?: return null
        view.getLocationOnScreen(origin)
        return PointerPoint(
            (overlay.geometry.width - 1) * point.x - origin[0],
            (overlay.geometry.height - 1) * point.y - origin[1],
        )
    }

    @Suppress("DEPRECATION")
    private fun matches(display: Display, geometry: PrimaryScreenGeometry): Boolean {
        if (display.state != Display.STATE_ON || display.rotation != geometry.rotation || keyguard.isKeyguardLocked) return false
        val metrics = android.util.DisplayMetrics()
        display.getRealMetrics(metrics)
        return metrics.widthPixels == geometry.width && metrics.heightPixels == geometry.height
    }

    private fun AndroidDisplayPoint.pointerPoint() = PointerPoint(x, y)

    private inline fun onMain(crossinline action: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) action() else main.post { action() }
    }

    private companion object { const val TAG = "PhoneScreenPointer" }
}
