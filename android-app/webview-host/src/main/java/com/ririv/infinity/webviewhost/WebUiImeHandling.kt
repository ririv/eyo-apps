package com.ririv.infinity.webviewhost

import android.animation.ValueAnimator
import android.os.Build
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw

data class HostImeAnimationFrame(
    val viewportHeightPx: Int,
    val bottomPx: Int,
    val safeBottomPx: Int,
    val gestureLeftPx: Int,
    val progress: Float,
    val running: Boolean,
    val web: HostImeWebDelivery = HostImeWebDelivery.Measured,
)

sealed interface WebUiImeHandling {
    data object Platform : WebUiImeHandling
    data class Host(val onFrame: (HostImeAnimationFrame) -> Unit) : WebUiImeHandling
}

internal fun installImeAnimationDispatcher(
    hostView: FrameLayout,
    onImeAnimation: (HostImeAnimationFrame) -> Unit,
): () -> Unit {
    val imeType = WindowInsetsCompat.Type.ime()
    val safeType = WindowInsetsCompat.Type.navigationBars()
    val gesturesType = WindowInsetsCompat.Type.systemGestures()
    fun WindowInsetsCompat.measure() = HostImeInsets(
        bottomPx = getInsets(imeType).bottom,
        safeBottomPx = getInsets(safeType).bottom,
        gestureLeftPx = getInsets(gesturesType).left,
    )

    fun WindowInsetsAnimationCompat.affectsIme() = typeMask and imeType != 0

    val dispatcher = HostImeFrameDispatcher<WindowInsetsAnimationCompat>(
        viewportHeight = { hostView.height },
        readCurrentInsets = { ViewCompat.getRootWindowInsets(hostView)?.measure() },
        onFrame = onImeAnimation,
    )
    ViewCompat.setOnApplyWindowInsetsListener(hostView) { _, insets ->
        dispatcher.onInsetsApplied(insets.measure())
        insets
    }
    ViewCompat.setWindowInsetsAnimationCallback(
        hostView,
        object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                if (!animation.affectsIme()) return
                dispatcher.onPrepare(animation)
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
                    // Android 11 在准备后、开始前取消时不再回调，导致后续静态 Insets 被一直忽略。
                    // 系统在 onPrepare 返回后才注册自己的绘制前回调；在这次遍历退出后检查，
                    // 让正常 onStart 先接管，只结束仍未开始的同一段动画。
                    // https://developer.android.com/reference/android/view/WindowInsetsAnimation.Callback#onPrepare(android.view.WindowInsetsAnimation)
                    hostView.doOnPreDraw {
                        hostView.post { dispatcher.onPreparationDrawCompleted(animation) }
                    }
                }
            }

            override fun onStart(
                animation: WindowInsetsAnimationCompat,
                bounds: WindowInsetsAnimationCompat.BoundsCompat,
            ): WindowInsetsAnimationCompat.BoundsCompat {
                if (!animation.affectsIme()) return bounds
                // onStart 之前已按终点布局；此时根 Insets 是目标，不能提前当成当前遮挡。
                // https://developer.android.com/reference/android/view/WindowInsetsAnimation.Callback#onStart(android.view.WindowInsetsAnimation,android.view.WindowInsetsAnimation.Bounds)
                val target = ViewCompat.getRootWindowInsets(hostView)?.measure()
                val interpolator = animation.interpolator
                val transition = if (Build.VERSION.SDK_INT >= 33 && target != null && interpolator != null) {
                    // 只有能读到系统动画倍速时才离开逐帧通道，避免开发者选项改变开合时长。
                    timedImeTransition(
                        target.bottomPx,
                        (animation.durationMillis * ValueAnimator.getDurationScale()).toLong(),
                        System.currentTimeMillis(),
                        interpolator::getInterpolation,
                    )
                } else null
                dispatcher.onStart(animation, transition)
                return bounds
            }

            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat {
                val current = dispatcher.currentAnimation
                if (current != null && runningAnimations.any { it === current }) {
                    dispatcher.onProgress(current, insets.measure(), current.interpolatedFraction)
                } else if (current == null && runningAnimations.none { it.affectsIme() }) {
                    dispatcher.onInsetsApplied(insets.measure())
                }
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (animation.affectsIme()) dispatcher.onEnd(animation)
            }
        },
    )
    hostView.post { ViewCompat.requestApplyInsets(hostView) }
    hostView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) dispatcher.onViewportChanged()
    }
    return {
        if (!dispatcher.replay()) ViewCompat.requestApplyInsets(hostView)
    }
}

internal fun WebView.useHostImeGeometry() {
    val ime = WindowInsetsCompat.Type.ime()
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        // 宿主已把 IME 几何送给页面。只从 WebView 的副本移除 IME，保留系统栏与切口。
        // Chromium 会在收到 IME 遮挡时清零 CSS 底部安全区，触发样式重算：
        // https://chromium.googlesource.com/chromium/src/+/refs/tags/153.0.8010.36/android_webview/java/src/org/chromium/android_webview/AwDisplayCutoutController.java
        val webInsets = WindowInsetsCompat.Builder(insets)
            .setInsets(ime, Insets.NONE)
            .setVisible(ime, false)
            .build()
        ViewCompat.onApplyWindowInsets(view, webInsets)
    }
}
