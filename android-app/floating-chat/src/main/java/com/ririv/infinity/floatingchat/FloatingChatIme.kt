package com.ririv.infinity.floatingchat

import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import kotlin.math.roundToInt

/** 协调浮窗的 IME Insets 与动画，窗口仍由调用方负责定位和切换焦点。 */
internal class FloatingChatIme(
    private val controls: View,
    private val windows: WindowManager,
    private val onPositionChanged: () -> Unit,
    private val onExitEditing: () -> Unit,
) {
    var bottom = 0
        private set
    // 键盘顶边高出窗口底基线的距离；键盘收起时为 0。
    var rise = 0
        private set
    private var wasShown = false
    private var animating = false

    val isHandlingBack: Boolean get() = wasShown || animating

    fun bindInsets() {
        controls.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                bottom = 0
                // 小悬浮窗收到的 IME Insets 只是与本窗口的重叠量，且随窗口移动滞后变化，只用它判断显隐；
                // 动画期间由动画回调推进位置，这里只处理没有动画回调的跳变。
                val shown = insets.isVisible(WindowInsets.Type.ime())
                if (!animating) {
                    val nextRise = targetRise()
                    if (nextRise != rise) {
                        rise = nextRise
                        onPositionChanged()
                    }
                }
                // 键盘被收起（返回键、点卡片外、输入法自身按钮）即退出编辑，交还下层 App 的焦点。
                // 收起动画开始时 Insets 已是终态，此时交出焦点会中断后续动画回调，留到 onEnd 再退出。
                if (wasShown && !shown && !animating) onExitEditing()
                wasShown = shown
            } else {
                bottom = @Suppress("DEPRECATION") insets.systemWindowInsetBottom
                onPositionChanged()
            }
            insets
        }
    }

    fun bindAnimation() {
        // 跟随系统键盘动画逐帧推卡片：onPrepare 记下起点，onStart 时整屏指标已是终点，进度用系统插值。
        if (Build.VERSION.SDK_INT >= 30) controls.setWindowInsetsAnimationCallback(
            object : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
                private var from = 0
                private var to = 0
                override fun onPrepare(animation: WindowInsetsAnimation) {
                    if (animation.typeMask and WindowInsets.Type.ime() == 0) return
                    animating = true
                    from = rise
                }
                override fun onStart(animation: WindowInsetsAnimation, bounds: WindowInsetsAnimation.Bounds) = bounds.also {
                    if (animation.typeMask and WindowInsets.Type.ime() != 0) to = targetRise()
                }
                override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>) = insets.also {
                    val ime = running.firstOrNull { it.typeMask and WindowInsets.Type.ime() != 0 } ?: return@also
                    rise = from + ((to - from) * ime.interpolatedFraction).roundToInt()
                    onPositionChanged()
                }
                override fun onEnd(animation: WindowInsetsAnimation) {
                    if (animation.typeMask and WindowInsets.Type.ime() == 0) return
                    animating = false
                    rise = targetRise()
                    onPositionChanged()
                    if (!wasShown) onExitEditing()
                }
            })
    }

    /** 键盘顶边高出窗口底基线的距离：取整屏 IME Insets，扣掉窗口已避让的系统栏。 */
    private fun targetRise(): Int {
        if (Build.VERSION.SDK_INT < 30) return 0
        val screen = windows.currentWindowMetrics.windowInsets
        if (!screen.isVisible(WindowInsets.Type.ime())) return 0
        return (screen.getInsets(WindowInsets.Type.ime()).bottom -
            screen.getInsets(WindowInsets.Type.systemBars()).bottom).coerceAtLeast(0)
    }

    /** 由仍持有焦点的卡片收起键盘，系统才会把收起动画回调给卡片；收起后由 Insets 监听退出编辑。 */
    fun hide() {
        if (Build.VERSION.SDK_INT >= 30 && wasShown) controls.windowInsetsController?.hide(WindowInsets.Type.ime())
        else {
            controls.context.getSystemService(InputMethodManager::class.java)
                .hideSoftInputFromWindow(controls.windowToken, 0)
            onExitEditing()
        }
    }
}
