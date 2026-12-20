package com.ririv.infinity.floatingchat

import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator

internal const val FLOATING_CHAT_BUBBLE_SIZE_DP = 48

/** 只在已定位的窗口内做形态过渡，不负责移动系统窗口。 */
internal class FloatingChatPanelTransition(
    private val controls: View,
    private val layout: WindowManager.LayoutParams,
    private val density: Float,
    private val isHidden: () -> Boolean,
    private val isBubble: () -> Boolean,
    private val onTouchGeometryChanged: () -> Unit,
) {
    fun onLayoutChanged() {
        if (revealing) controls.postOnAnimation(::revealed)
    }

    private var revealing = false
    val awaitingLayout: Boolean get() = revealing
    // 切换前气泡的窗口位置（相对屏幕中线的横向偏移、距基线的底边高度）；展开时卡片从这里长出。
    private var revealFromX = 0
    private var revealFromY = 0

    fun reveal(fromX: Int, fromY: Int) {
        revealing = true
        revealFromX = fromX
        revealFromY = fromY
        // 形态被其他途径切换时会打断收起动画，其结束回调不再触发。
        collapsing = false
        controls.animate().cancel()
        onTouchGeometryChanged()
        controls.visibility = View.INVISIBLE
        // 尺寸未变化时不会触发布局回调，兜底显示。
        controls.postDelayed(::revealed, 120)
    }

    // 新位置在下一帧随重新布局一起生效，此时再显示，并在窗口内部做过渡：窗口本身不再移动，不会跳。
    private fun revealed() {
        if (!revealing) return
        revealing = false
        // 隐藏期间切换了形态（如长按进入 App 时收成气泡），保持隐藏，待恢复时再显示。
        if (isHidden()) {
            controls.alpha = 1f
            controls.scaleX = 1f
            controls.scaleY = 1f
            return
        }
        onTouchGeometryChanged()
        controls.visibility = View.VISIBLE
        if (isBubble()) {
            // 卡片已在原位缩成气泡并淡出，气泡只需轻微放大淡入接上。
            controls.pivotX = controls.width / 2f
            controls.pivotY = controls.height / 2f
            controls.alpha = 0f
            controls.scaleX = .85f
            controls.scaleY = .85f
            controls.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
                .setInterpolator(DecelerateInterpolator()).start()
            return
        }
        shrinkToBubble(revealFromX, revealFromY)
        controls.alpha = 0f
        controls.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
            .setInterpolator(PathInterpolator(.2f, 0f, 0f, 1f)).start()
    }

    /**
     * 设置轴心，使卡片缩到气泡大小时恰好落在气泡窗口的位置（x 为相对屏幕中线的偏移，y 为底边距基线的高度）；
     * apply 为 true 时直接缩到该状态。返回缩放比例。
     */
    private fun shrinkToBubble(x: Int, y: Int, apply: Boolean = true): Pair<Float, Float> {
        val bubble = FLOATING_CHAT_BUBBLE_SIZE_DP * density
        val width = controls.width.coerceAtLeast(1).toFloat()
        val height = controls.height.coerceAtLeast(1).toFloat()
        val scaleX = (bubble / width).coerceAtMost(1f)
        val scaleY = (bubble / height).coerceAtMost(1f)
        // 气泡左上角在卡片坐标中的位置；缩放 s 时轴心 p 满足 p·(1-s) = 目标左上角。
        val left = (width / 2 + x - layout.x - bubble / 2).coerceIn(0f, width - bubble)
        val top = (layout.y + height - y - bubble).coerceIn(0f, height - bubble)
        controls.pivotX = if (scaleX < 1f) left / (1 - scaleX) else width / 2
        controls.pivotY = if (scaleY < 1f) top / (1 - scaleY) else height / 2
        if (apply) {
            controls.scaleX = scaleX
            controls.scaleY = scaleY
        }
        return scaleX to scaleY
    }

    private var collapsing = false

    /** 收起时卡片先在原窗口内缩向气泡将出现的位置并淡出，结束后再切换形态，窗口不移动。 */
    fun collapse(toX: Int, toY: Int, done: () -> Unit) {
        if (collapsing) return
        collapsing = true
        controls.animate().cancel()
        val (scaleX, scaleY) = shrinkToBubble(toX, toY, apply = false)
        controls.animate().alpha(0f).scaleX(scaleX).scaleY(scaleY)
            .setDuration(220).setInterpolator(PathInterpolator(.4f, 0f, .2f, 1f))
            .withEndAction {
                collapsing = false
                done()
            }.start()
    }
}
