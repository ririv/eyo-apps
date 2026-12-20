package com.ririv.infinity.screenguidance

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.compose.remote.player.view.RemoteComposePlayer
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Owns one transient, touch-through drawing on the shared passive main-screen window. */
@SuppressLint("RestrictedApiAndroidX", "RestrictedApi")
class ScreenGuidanceOverlay(private val window: PrimaryScreenPassiveOverlay) {
    private data class Mounted(val thread: String, val view: View, val monitor: Job)

    private val main = Handler(Looper.getMainLooper())
    private var mounted: Mounted? = null
    private val expire = Runnable { clear() }

    fun show(thread: String, width: Int, height: Int, drawing: GuidanceDrawing, valid: suspend () -> Boolean) {
        checkMain()
        val context = window.windowContext
        check(Settings.canDrawOverlays(context)) { "请先授予悬浮窗权限，才能显示 AI 标注" }
        val density = context.resources.displayMetrics.density
        val document = RemoteGuidanceDocument(width, height, density).compile(drawing)
        val view = RemoteComposePlayer(context).apply {
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setDocument(document)
        }
        clear()
        window.attachGuidance(view)
        val monitor = CoroutineScope(Dispatchers.Main.immediate).launch {
            while (true) {
                delay(CHECK_MS)
                if (!Settings.canDrawOverlays(context) || !valid()) {
                    if (mounted?.view === view) clear()
                    break
                }
            }
        }
        mounted = Mounted(thread, view, monitor)
        view.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            // 不把旧截图的坐标拉伸到新视口，含横竖屏和显示裁剪变化。
            if (mounted?.view === view && (r - l != width || b - t != height)) view.post {
                if (mounted?.view === view) clear()
            }
        }
        try {
            window.showGuidance(view)
        } catch (error: RuntimeException) {
            clear()
            throw error
        }
        main.postDelayed(expire, DURATION_MS)
    }

    fun clear(thread: String? = null) {
        checkMain()
        val active = mounted ?: return
        if (thread != null && active.thread != thread) return
        main.removeCallbacks(expire)
        active.monitor.cancel()
        mounted = null
        window.detachGuidance(active.view)
    }

    private fun checkMain() = check(Looper.myLooper() == main.looper)

    companion object {
        const val DURATION_MS = 45_000L
        private const val CHECK_MS = 150L
    }
}
