package com.ririv.infinity.agentpointer

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** Shares one touch-through window for passive visuals on the main display. */
class PrimaryScreenPassiveOverlay(context: Context) {
    private val application = context.applicationContext
    private val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    val windowContext: Context by lazy {
        val screen = checkNotNull(application.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        application.createDisplayContext(screen).let { if (Build.VERSION.SDK_INT >= 30) it.createWindowContext(type, null) else it }
    }
    private val windows by lazy { windowContext.getSystemService(WindowManager::class.java) }
    private var surface: Surface? = null
    private var replies: View? = null
    private var pointer: View? = null
    private var guidance: View? = null

    fun attachReplies(view: View, width: Int, height: Int) {
        check(replies == null)
        val layer = obtainSurface()
        view.visibility = View.INVISIBLE
        view.translationY = 0f
        layer.replyArea.addView(view, FrameLayout.LayoutParams(width, height, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        replies = view
    }

    fun placeReplies(view: View, bottomOffset: Int) {
        check(replies === view)
        view.translationY = -bottomOffset.toFloat()
    }

    fun showReplies(view: View, visible: Boolean) {
        check(replies === view)
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        updatePresentation(checkNotNull(surface))
    }

    fun detachReplies(view: View) {
        check(replies === view)
        checkNotNull(surface).replyArea.removeView(view)
        replies = null
        releaseIfEmpty()
    }

    fun attachPointer(view: View) {
        check(pointer == null)
        val layer = obtainSurface()
        view.visibility = View.INVISIBLE
        layer.root.addView(view, FrameLayout.LayoutParams(-1, -1))
        pointer = view
    }

    fun showPointer(view: View, visible: Boolean) {
        check(pointer === view)
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        updatePresentation(checkNotNull(surface))
    }

    fun detachPointer(view: View) {
        check(pointer === view)
        checkNotNull(surface).root.removeView(view)
        pointer = null
        releaseIfEmpty()
    }

    fun attachGuidance(view: View) {
        check(guidance == null)
        val layer = obtainSurface()
        view.visibility = View.INVISIBLE
        layer.root.addView(view, FrameLayout.LayoutParams(-1, -1))
        guidance = view
    }

    fun showGuidance(view: View) {
        check(guidance === view)
        view.visibility = View.VISIBLE
        updatePresentation(checkNotNull(surface))
    }

    fun detachGuidance(view: View) {
        check(guidance === view)
        checkNotNull(surface).root.removeView(view)
        guidance = null
        releaseIfEmpty()
    }

    private fun obtainSurface(): Surface {
        surface?.let { return it }
        val root = FrameLayout(windowContext).apply {
            visibility = View.INVISIBLE
        }
        val replyArea = FrameLayout(windowContext)
        root.addView(replyArea, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, insets ->
            // 回复继续避开系统栏，指针仍以整块主屏的截图坐标定位。
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                replyArea.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                replyArea.setPadding(insets.stableInsetLeft, insets.stableInsetTop, insets.stableInsetRight, insets.stableInsetBottom)
            }
            insets
        }
        val maxAlpha = if (Build.VERSION.SDK_INT >= 31)
            windowContext.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch else 1f
        val visibleAlpha = primaryScreenPassiveAlpha(maxAlpha)
        val params = WindowManager.LayoutParams(-1, -1, type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= 30) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            alpha = 0f
            title = "Eyo passive content"
        }
        // Compose 的窗口重组器读取窗口根视图的 owner；退出回复展示不代表共享窗口已释放。
        val owner = SurfaceOwner()
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        try {
            windows.addView(root, params)
        } catch (error: RuntimeException) {
            owner.destroy()
            throw error
        }
        return Surface(root, replyArea, owner, params, visibleAlpha).also { surface = it }
    }

    private fun updatePresentation(layer: Surface) {
        val showsVisuals = replies?.visibility == View.VISIBLE || pointer?.visibility == View.VISIBLE ||
            guidance?.visibility == View.VISIBLE
        val alpha = if (showsVisuals) layer.visibleAlpha else 0f
        if (layer.params.alpha != alpha) {
            layer.params.alpha = alpha
            windows.updateViewLayout(layer.root, layer.params)
        }
        layer.root.visibility = if (showsVisuals) View.VISIBLE else View.INVISIBLE
    }

    private fun releaseIfEmpty() {
        val layer = checkNotNull(surface)
        if (replies != null || pointer != null || guidance != null) {
            updatePresentation(layer)
            return
        }
        surface = null
        try {
            windows.removeViewImmediate(layer.root)
        } finally {
            layer.owner.destroy()
        }
    }

    private data class Surface(
        val root: FrameLayout,
        val replyArea: FrameLayout,
        val owner: SurfaceOwner,
        val params: WindowManager.LayoutParams,
        val visibleAlpha: Float,
    )

    private class SurfaceOwner : SavedStateRegistryOwner {
        override val lifecycle = LifecycleRegistry(this)
        private val state = SavedStateRegistryController.create(this)
        override val savedStateRegistry get() = state.savedStateRegistry

        init {
            state.performAttach()
            state.performRestore(null)
            lifecycle.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }
}
