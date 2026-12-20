package com.ririv.infinity.webviewhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostImeFrameDispatcherTest {
    private val closed = HostImeInsets(bottomPx = 0, safeBottomPx = 24, gestureLeftPx = 18)
    private val open = closed.copy(bottomPx = 320)

    private class Harness {
        var height = 800
        var insets: HostImeInsets? = null
        val frames = mutableListOf<HostImeAnimationFrame>()
        val dispatcher = HostImeFrameDispatcher<Any>({ height }, { insets }, { frames.add(it) })
    }

    private fun Harness.startOpening(): Any {
        val animation = Any()
        dispatcher.onInsetsApplied(closed)
        dispatcher.onPrepare(animation)
        dispatcher.onStart(animation, timedImeTransition(320, 285, 1000) { it })
        dispatcher.onProgress(animation, closed.copy(bottomPx = 80), 0.25f)
        assertEquals(HostImeWebDelivery.NativeOnly, frames.last().web)
        return animation
    }

    @Test
    fun `窗口变化用最近实测位置重建坐标并持续转发到结束`() {
        val h = Harness()
        val animation = h.startOpening()
        h.insets = open
        h.height = 640
        h.dispatcher.onViewportChanged()
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 160), 0.5f)
        h.dispatcher.onEnd(animation)

        assertEquals(
            listOf(
                HostImeAnimationFrame(640, 80, 24, 18, 0.25f, true),
                HostImeAnimationFrame(640, 160, 24, 18, 0.5f, true),
                HostImeAnimationFrame(640, 320, 24, 18, 1f, false),
            ),
            h.frames.takeLast(3),
        )
    }

    @Test
    fun `仅导航栏高度改变也会中止定时曲线并转发下一帧`() {
        val h = Harness()
        val animation = h.startOpening()
        val resized = closed.copy(bottomPx = 80, safeBottomPx = 40)
        h.dispatcher.onProgress(animation, resized, 0.3f)
        h.dispatcher.onProgress(animation, resized.copy(bottomPx = 180), 0.55f)
        assertEquals(
            listOf(
                HostImeAnimationFrame(800, 80, 40, 18, 0.3f, true),
                HostImeAnimationFrame(800, 180, 40, 18, 0.55f, true),
            ),
            h.frames.takeLast(2),
        )
    }

    @Test
    fun `反向曲线和上一帧同高也必须发送且迟到的旧回调不能结束它`() {
        val h = Harness()
        val opening = h.startOpening()
        val closing = Any()
        val curve = timedImeTransition(0, 240, 1080) { it * it }!!
        val offset = h.frames.size
        h.dispatcher.onPrepare(closing)
        h.dispatcher.onStart(closing, curve)
        h.dispatcher.onProgress(opening, open, 1f)
        h.dispatcher.onEnd(opening)
        h.dispatcher.onProgress(closing, closed.copy(bottomPx = 40), 0.5f)
        h.insets = closed
        h.dispatcher.onEnd(closing)
        assertEquals(
            listOf(
                HostImeAnimationFrame(800, 80, 24, 18, 0f, true, curve),
                HostImeAnimationFrame(800, 40, 24, 18, 0.5f, true, HostImeWebDelivery.NativeOnly),
                HostImeAnimationFrame(800, 0, 24, 18, 0f, false),
            ),
            h.frames.drop(offset),
        )
    }

    @Test
    fun `没有固定时长的手势按实测位置往返而不采样曲线`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onInsetsApplied(open)
        h.dispatcher.onPrepare(animation)
        h.dispatcher.onStart(animation, timedImeTransition(0, -1, 1000) { error("手势无固定曲线") })
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 110), 0.65f)
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 230), 0.28f)
        h.insets = open
        h.dispatcher.onEnd(animation)
        assertEquals(listOf(320, 110, 230, 320), h.frames.map { it.bottomPx })
        assertTrue(h.frames.all { it.web == HostImeWebDelivery.Measured })
        assertFalse(h.frames.last().running)
    }

    @Test
    fun `定时开合只桥接曲线和真实终点而原生仍收到每个位置`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onInsetsApplied(closed)
        h.dispatcher.onPrepare(animation)
        val curve = timedImeTransition(320, 285, 1000) { it * it }!!
        assertEquals(0.25f, curve.samples[32])
        h.dispatcher.onStart(animation, curve)
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 80), 0.25f)
        h.dispatcher.onProgress(animation, open, 1f)
        h.insets = open
        h.dispatcher.onEnd(animation)

        assertEquals(listOf(0, 0, 80, 320, 320), h.frames.map { it.bottomPx })
        val web = h.frames.drop(1).filter { it.web != HostImeWebDelivery.NativeOnly }
        assertEquals(listOf(curve, HostImeWebDelivery.Measured), web.map { it.web })
        assertFalse(web.last().running)
    }

    @Test
    fun `定时收起期间重连后由当前实测位置继续直到结束`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onInsetsApplied(open)
        h.dispatcher.onPrepare(animation)
        h.dispatcher.onStart(animation, timedImeTransition(0, 250, 1000) { it })
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 240), 0.25f)
        h.dispatcher.replay()
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 140), 0.55f)
        h.insets = closed
        h.dispatcher.onEnd(animation)
        assertEquals(listOf(240, 140, 0), h.frames.takeLast(3).map { it.bottomPx })
        assertTrue(h.frames.takeLast(3).all { it.web == HostImeWebDelivery.Measured })
    }

    @Test
    fun `准备动画后先收到的目标尺寸不提前发布`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onInsetsApplied(closed)
        h.dispatcher.onPrepare(animation)
        h.insets = open
        h.dispatcher.onInsetsApplied(open)
        h.height = 840
        h.dispatcher.onViewportChanged()

        assertEquals(listOf(0, 0), h.frames.map { it.bottomPx })
        assertEquals(840, h.frames.last().viewportHeightPx)
        h.dispatcher.onStart(animation)
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 90), 0.25f)
        assertEquals(HostImeAnimationFrame(840, 90, 24, 18, 0.25f, true), h.frames.last())
    }

    @Test
    fun `收起中再次弹出时迟到的旧帧和结束不打断新动画`() {
        val h = Harness()
        val close = Any()
        val reopen = Any()
        h.dispatcher.onInsetsApplied(open)
        h.dispatcher.onPrepare(close)
        h.dispatcher.onStart(close)
        h.dispatcher.onProgress(close, closed.copy(bottomPx = 150), 0.6f)
        h.dispatcher.onPrepare(reopen)
        h.insets = open
        h.dispatcher.onInsetsApplied(open)
        h.dispatcher.onProgress(close, closed.copy(bottomPx = 60), 0.8f)
        h.dispatcher.onEnd(close)
        h.dispatcher.onStart(reopen)
        h.dispatcher.onProgress(reopen, closed.copy(bottomPx = 205), 0.35f)
        h.dispatcher.onEnd(reopen)

        assertEquals(listOf(320, 150, 205, 320), h.frames.map { it.bottomPx })
        assertEquals(listOf(false, true, true, false), h.frames.map { it.running })
    }

    @Test
    fun `动画中桥接重连强制重放最近实测帧而不是目标尺寸`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onPrepare(animation)
        h.insets = open
        h.dispatcher.onStart(animation)
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 153), 0.3f)
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 153), 0.4f)
        assertEquals(1, h.frames.size)

        assertTrue(h.dispatcher.replay())
        assertEquals(2, h.frames.size)
        assertEquals(HostImeAnimationFrame(800, 153, 24, 18, 0.4f, true), h.frames.last())
    }

    @Test
    fun `系统没有动画时应用通知立即更新真实尺寸`() {
        val h = Harness()
        h.dispatcher.onInsetsApplied(open)
        h.dispatcher.onInsetsApplied(closed)

        assertEquals(listOf(320, 0), h.frames.map { it.bottomPx })
        assertTrue(h.frames.none { it.running })
    }

    @Test
    fun `仅左侧系统手势区变化也必须重新通知 Web`() {
        val h = Harness()
        h.dispatcher.onInsetsApplied(closed)
        h.dispatcher.onInsetsApplied(closed.copy(gestureLeftPx = 30))

        assertEquals(listOf(18, 30), h.frames.map { it.gestureLeftPx })
        assertEquals(listOf(24, 24), h.frames.map { it.safeBottomPx })
    }

    @Test
    fun `最后进度帧已经到达目标时仍然通知结束`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onPrepare(animation)
        h.dispatcher.onStart(animation)
        h.dispatcher.onProgress(animation, open, 1f)
        h.insets = open
        h.dispatcher.onEnd(animation)
        h.dispatcher.onInsetsApplied(open)

        assertEquals(listOf(true, false), h.frames.map { it.running })
        assertEquals(listOf(320, 320), h.frames.map { it.bottomPx })
    }

    @Test
    fun `仅收到准备回调的动画在确认取消后恢复静态更新`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onInsetsApplied(closed)
        h.dispatcher.onPrepare(animation)
        h.dispatcher.onInsetsApplied(open)

        // Android 11 未发开始或结束，绘制后读取实际 Insets，而不是重放之前的目标值。
        h.insets = closed.copy(safeBottomPx = 40)
        h.dispatcher.onPreparationDrawCompleted(animation)
        h.dispatcher.onInsetsApplied(open)

        assertEquals(
            listOf(
                HostImeAnimationFrame(800, 0, 24, 18, 0f, false),
                HostImeAnimationFrame(800, 0, 40, 18, 0f, false),
                HostImeAnimationFrame(800, 320, 24, 18, 1f, false),
            ),
            h.frames,
        )
    }

    @Test
    fun `绘制后检查不会清掉已开始但尚无进度的动画`() {
        val h = Harness()
        val animation = Any()
        h.dispatcher.onInsetsApplied(closed)
        h.dispatcher.onPrepare(animation)
        h.insets = open
        h.dispatcher.onStart(animation)
        h.dispatcher.onPreparationDrawCompleted(animation)
        h.dispatcher.onProgress(animation, closed.copy(bottomPx = 90), 0.25f)

        assertEquals(listOf(0, 90), h.frames.map { it.bottomPx })
        assertTrue(h.frames.last().running)
    }

    @Test
    fun `旧动画的绘制后检查不会清掉尚未开始的新动画`() {
        val h = Harness()
        val old = Any()
        val current = Any()
        h.dispatcher.onInsetsApplied(closed)
        h.dispatcher.onPrepare(old)
        h.dispatcher.onPrepare(current)
        h.insets = open
        h.dispatcher.onPreparationDrawCompleted(old)
        h.dispatcher.onStart(current)
        h.dispatcher.onProgress(current, closed.copy(bottomPx = 90), 0.25f)

        assertEquals(listOf(0, 90), h.frames.map { it.bottomPx })
        assertTrue(h.frames.last().running)
    }

    @Test
    fun `等待有效测量和首次布局 不发送猜测尺寸`() {
        val h = Harness()
        h.height = 0
        assertFalse(h.dispatcher.replay())
        h.dispatcher.onInsetsApplied(open)
        assertTrue(h.frames.isEmpty())

        h.height = 800
        h.insets = open
        h.dispatcher.onViewportChanged()
        assertEquals(listOf(HostImeAnimationFrame(800, 320, 24, 18, 1f, false)), h.frames)
    }
}
