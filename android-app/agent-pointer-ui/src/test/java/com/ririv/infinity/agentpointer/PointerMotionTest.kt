package com.ririv.infinity.agentpointer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PointerMotionTest {
    @Test
    fun swipeInterpolatesAndFadesAtTarget() {
        val motion = PointerMotion()
        val from = PointerPoint(0f, 0f)
        val to = PointerPoint(1f, 0.5f)
        motion.contact(from, to, 100, 200)
        assertEquals(PointerPoint(0.5f, 0.25f), motion.frame(200)?.point)
        motion.release(280, pulse = false)
        assertEquals(to, motion.frame(280)?.point)
        assertEquals(1f, motion.frame(280)?.scale)
        assertEquals(1f, motion.frame(3_279)?.alpha)
        assertEquals(0.5f, motion.frame(3_370)?.alpha)
        assertNull(motion.frame(3_460))
    }

    @Test
    fun tapPulsesAndClears() {
        val motion = PointerMotion()
        val point = PointerPoint(0.5f, 0.5f)
        motion.contact(point, point, 0, 0)
        motion.release(5, pulse = true)
        assertEquals(0.75f, motion.frame(5)?.scale)
        assertEquals(0L, motion.nextFrameDelayMillis(114))
        assertEquals(2_890L, motion.nextFrameDelayMillis(115))
        assertEquals(1f, motion.frame(115)?.scale)
        assertEquals(0L, motion.nextFrameDelayMillis(3_005))
        assertEquals(0.5f, motion.frame(3_095)?.alpha)
        motion.clear()
        assertNull(motion.frame(3_096))
    }

    @Test
    fun aNewTapMovesTheVisiblePointerAndStartsItsOwnIdleTimer() {
        val motion = PointerMotion()
        val first = PointerPoint(0.2f, 0.3f)
        val second = PointerPoint(0.7f, 0.6f)
        motion.contact(first, first, 0, 0)
        motion.release(100, pulse = true)
        assertEquals(first, motion.frame(1_000)?.point)
        motion.contact(second, second, 1_000, 0)
        assertEquals(second, motion.frame(1_000)?.point)
        motion.release(1_050, pulse = true)
        assertEquals(1f, motion.frame(3_280)?.alpha)
        assertEquals(second, motion.frame(4_049)?.point)
        assertNull(motion.frame(4_230))
    }
}
