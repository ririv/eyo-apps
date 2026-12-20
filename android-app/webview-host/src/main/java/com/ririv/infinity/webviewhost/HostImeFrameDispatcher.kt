package com.ririv.infinity.webviewhost

/** Measured system insets in the host window's pixel coordinates. */
internal data class HostImeInsets(val bottomPx: Int, val safeBottomPx: Int, val gestureLeftPx: Int)

/** Tracks measured insets for native consumers and selects how Web receives each transition. */
internal class HostImeFrameDispatcher<Animation : Any>(
    private val viewportHeight: () -> Int,
    private val readCurrentInsets: () -> HostImeInsets?,
    private val onFrame: (HostImeAnimationFrame) -> Unit,
) {
    private sealed interface ActiveAnimation<out Animation> {
        val animation: Animation

        data class Prepared<Animation>(override val animation: Animation) : ActiveAnimation<Animation>
        data class Running<Animation>(
            override val animation: Animation,
            val delivery: HostImeWebDelivery,
        ) : ActiveAnimation<Animation>
    }

    private sealed interface Measurement {
        val insets: HostImeInsets

        data class Settled(override val insets: HostImeInsets) : Measurement
        data class Moving(override val insets: HostImeInsets, val progress: Float) : Measurement
    }

    private var activeAnimation: ActiveAnimation<Animation>? = null
    val currentAnimation: Animation?
        get() = activeAnimation?.animation
    private var measured: Measurement? = null
    private var lastPublished: HostImeAnimationFrame? = null

    fun onPrepare(animation: Animation) {
        activeAnimation = ActiveAnimation.Prepared(animation)
    }

    fun onStart(animation: Animation, transition: HostImeWebDelivery.Start? = null) {
        val prepared = activeAnimation as? ActiveAnimation.Prepared ?: return
        if (animation !== prepared.animation) return
        val start = measured?.insets
        if (transition == null || start == null || viewportHeight() <= 0 ||
            start.bottomPx == transition.targetBottomPx
        ) {
            activeAnimation = ActiveAnimation.Running(animation, HostImeWebDelivery.Measured)
            return
        }
        // Start 描述新一段动画，不是一个新位置。反向时起点可能恰好等于上次发布值，
        // 所以必须绕过位置去重发出曲线；中途继续采样，供原生输入栏和重连使用。
        activeAnimation = ActiveAnimation.Running(animation, HostImeWebDelivery.NativeOnly)
        measured = Measurement.Moving(start, 0f)
        publish(force = true, delivery = transition)
    }

    fun onPreparationDrawCompleted(animation: Animation) {
        val prepared = activeAnimation as? ActiveAnimation.Prepared ?: return
        if (animation === prepared.animation) settle()
    }

    fun onInsetsApplied(insets: HostImeInsets) {
        // 动画开始前的 onApplyWindowInsets 已经是目标值，不能盖过当前屏幕位置。
        if (currentAnimation != null) return
        measured = Measurement.Settled(insets)
        publish()
    }

    fun onProgress(animation: Animation, insets: HostImeInsets, progress: Float) {
        val running = activeAnimation as? ActiveAnimation.Running ?: return
        if (animation !== running.animation) return
        val previous = lastPublished
        val changed = previous?.safeBottomPx != insets.safeBottomPx ||
            previous.gestureLeftPx != insets.gestureLeftPx || previous.viewportHeightPx != viewportHeight()
        if (changed) resumeMeasurements()
        measured = Measurement.Moving(insets, progress.coerceIn(0f, 1f))
        publish(delivery = if (changed) HostImeWebDelivery.Measured else running.delivery)
    }

    fun onEnd(animation: Animation) {
        if (animation !== currentAnimation) return
        settle()
    }

    private fun settle() {
        activeAnimation = null
        measured = readCurrentInsets()?.let { Measurement.Settled(it) }
        publish()
    }

    fun onViewportChanged() {
        resumeMeasurements()
        if (currentAnimation == null) {
            readCurrentInsets()?.let { measured = Measurement.Settled(it) }
        }
        publish()
    }

    fun replay(): Boolean {
        resumeMeasurements()
        // 重连时重放最近一次真实测量，不读取动画尚未到达的目标 inset。
        if (measured == null && currentAnimation == null) {
            measured = readCurrentInsets()?.let { Measurement.Settled(it) }
        }
        return publish(force = true)
    }

    // 旋转、重连后旧曲线的坐标系或时间原点已经失效。
    private fun resumeMeasurements() {
        val active = activeAnimation as? ActiveAnimation.Running ?: return
        if (active.delivery == HostImeWebDelivery.NativeOnly) {
            activeAnimation = active.copy(delivery = HostImeWebDelivery.Measured)
        }
    }

    private fun publish(
        force: Boolean = false,
        delivery: HostImeWebDelivery = HostImeWebDelivery.Measured,
    ): Boolean {
        val sample = measured ?: return false
        val height = viewportHeight()
        if (height <= 0) return false
        val running = sample is Measurement.Moving
        val previous = lastPublished
        // 实测末帧可能和静止帧同高。running 的变化必须发布，否则 Web 将一直保留平移。
        if (!force && previous?.viewportHeightPx == height && previous.bottomPx == sample.insets.bottomPx &&
            previous.safeBottomPx == sample.insets.safeBottomPx &&
            previous.gestureLeftPx == sample.insets.gestureLeftPx && previous.running == running
        ) return true

        val frame = HostImeAnimationFrame(
            viewportHeightPx = height,
            bottomPx = sample.insets.bottomPx,
            safeBottomPx = sample.insets.safeBottomPx,
            gestureLeftPx = sample.insets.gestureLeftPx,
            progress = when (sample) {
                is Measurement.Moving -> sample.progress
                is Measurement.Settled -> if (sample.insets.bottomPx > 0) 1f else 0f
            },
            running = running,
            web = delivery,
        )
        lastPublished = frame
        onFrame(frame)
        return true
    }
}
