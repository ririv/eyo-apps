package com.ririv.infinity.androidviewinput

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchSequencesTest {
    @Test
    fun dragInterpolatesFramesAcrossRequestedDuration() {
        val sequence = TouchSequences.drag(
            startX = 10f,
            startY = 20f,
            endX = 40f,
            endY = 80f,
            durationMillis = 120L,
            steps = 2,
        )

        assertEquals(listOf(0L, 40L, 80L, 120L), sequence.frames.map(TouchFrame::elapsedMillis))
        val firstMove = sequence.frames[1] as TouchFrame.Move
        assertEquals(20f, firstMove.contacts.single().x)
        assertEquals(40f, firstMove.contacts.single().y)
    }

    @Test
    fun pinchEndsAtRequestedDistance() {
        val sequence = TouchSequences.pinch(
            centerX = 100f,
            centerY = 200f,
            startDistance = 100f,
            endDistance = 240f,
            durationMillis = 160L,
            steps = 4,
        )

        val finalMove = sequence.frames.filterIsInstance<TouchFrame.Move>().last()
        assertEquals(240f, finalMove.contacts[1].x - finalMove.contacts[0].x)
        assertTrue(sequence.frames.last() is TouchFrame.Up)
    }
}
