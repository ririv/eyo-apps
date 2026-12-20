package com.ririv.infinity.floatingchat

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.ririv.infinity.nativecomposer.NativeIcon
import kotlin.math.abs
import kotlin.math.roundToInt

/** 收键盘和拖拽关闭共用一个辅助窗口；模式决定触摸边界与不透明度。 */
internal class FloatingChatAuxiliaryWindow(
    context: Context,
    private val windows: WindowManager,
    windowType: Int,
    private val density: Float,
    private val passiveWindowOpacity: Float,
    forTarget: (WindowManager.LayoutParams) -> WindowManager.LayoutParams,
    private val isAttached: () -> Boolean,
    private val onTouchGeometryChanged: () -> Unit,
) {
    val view = FrameLayout(context).apply { visibility = View.GONE }
    val params = forTarget(WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        windowType,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    )).apply {
        gravity = Gravity.TOP or Gravity.START
        alpha = 0f
        if (Build.VERSION.SDK_INT >= 33) setCanPlayMoveAnimation(false)
    }
    private val auxiliaryDefaultInsets = if (Build.VERSION.SDK_INT >= 30) params.fitInsetsTypes else 0
    private var auxiliaryMode by mutableStateOf(FloatingAuxiliaryMode.IDLE)
    private val finishTargetFade = Runnable { update(FloatingAuxiliaryEvent.FADE_ENDED) }
    private var targetInset by mutableStateOf(0)

    // 拖动气泡时底部中央出现关闭目标；hot 表示气泡已进入目标范围，松手即关闭。
    private var targetHot by mutableStateOf(false)
    val isCloseTargetHot: Boolean get() = targetHot

    fun bindKeyboardDismiss(hideIme: () -> Unit) {
        view.setOnTouchListener { _, event ->
            if (auxiliaryMode != FloatingAuxiliaryMode.KEYBOARD_CATCHER) return@setOnTouchListener false
            if (event.actionMasked == MotionEvent.ACTION_DOWN) hideIme()
            true
        }
    }

    fun cancelFade() {
        view.removeCallbacks(finishTargetFade)
    }

    fun update(event: FloatingAuxiliaryEvent) {
        if (!isAttached()) return
        val next = auxiliaryMode.after(event)
        if (next == auxiliaryMode) return
        view.removeCallbacks(finishTargetFade)
        auxiliaryMode = next
        onTouchGeometryChanged()
        if (next != FloatingAuxiliaryMode.DRAG_TARGET) targetHot = false
        val idle = next == FloatingAuxiliaryMode.IDLE
        if (idle) view.visibility = View.GONE
        params.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (if (idle) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0)
        params.height = if (next.showsCloseTarget) (TARGET_SCRIM * density).roundToInt()
            else WindowManager.LayoutParams.MATCH_PARENT
        params.gravity = if (next.showsCloseTarget) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            else Gravity.TOP or Gravity.START
        params.alpha = when (next) {
            FloatingAuxiliaryMode.IDLE -> 0f
            FloatingAuxiliaryMode.KEYBOARD_CATCHER -> passiveWindowOpacity
            // 拖动由气泡窗口持有，关闭目标可按完整不透明度绘制。
            FloatingAuxiliaryMode.DRAG_TARGET, FloatingAuxiliaryMode.DRAG_FADE -> 1f
        }
        if (Build.VERSION.SDK_INT >= 30) {
            params.fitInsetsTypes = if (next.showsCloseTarget) 0 else auxiliaryDefaultInsets
            if (next == FloatingAuxiliaryMode.DRAG_TARGET)
                targetInset = windows.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.systemBars()).bottom
        }
        windows.updateViewLayout(view, params)
        if (!idle) view.visibility = View.VISIBLE
        if (next == FloatingAuxiliaryMode.DRAG_FADE) view.postDelayed(finishTargetFade, 200L)
    }

    fun trackBubble(x: Int, centerY: Int, systemBottom: Int, onHit: () -> Unit) {
        if (auxiliaryMode != FloatingAuxiliaryMode.DRAG_TARGET) return
        // 只由目标表达命中；气泡仍跟随手指。
        val targetCenter = systemBottom + ((TARGET_BOTTOM + TARGET_SIZE / 2f) * density).roundToInt()
        val hot = abs(x) < TARGET_RANGE * density && abs(centerY - targetCenter) < TARGET_RANGE * density
        if (hot && !targetHot) onHit()
        targetHot = hot
    }

    @Composable
    fun CloseTarget() {
        val shown by animateFloatAsState(
            if (auxiliaryMode == FloatingAuxiliaryMode.DRAG_TARGET) 1f else 0f,
            tween(180), label = "target-shown",
        )
        if (!auxiliaryMode.showsCloseTarget) return
        val scale by animateFloatAsState(if (targetHot) 1.15f else 1f, spring(dampingRatio = .6f), label = "target-hot")
        val inset = with(LocalDensity.current) { targetInset.toDp() }
        // 底部渐变压暗任意壁纸与应用内容，保证关闭目标在浅色、深色背景上都清晰。
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .32f)))),
            contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.padding(bottom = inset + TARGET_BOTTOM.dp).size(TARGET_SIZE.dp).graphicsLayer {
                translationY = (1 - shown) * 24 * density
                scaleX = scale
                scaleY = scale
            }.background(if (targetHot) Color.White else Color.Black.copy(alpha = .55f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = if (targetHot) 0f else .24f), CircleShape),
                contentAlignment = Alignment.Center) {
                NativeIcon("close", if (targetHot) Color.Black else Color.White, Modifier.size(24.dp))
            }
        }
    }
}

private const val TARGET_SIZE = 56
private const val TARGET_BOTTOM = 48
private const val TARGET_RANGE = 64
private const val TARGET_SCRIM = 200
