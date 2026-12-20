package com.ririv.infinity.androidviewinput

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TouchSequenceTest {
    @Test
    fun arbitraryMultiTouchSequencePreservesFrames() {
        val first = TouchContact(id = 4, x = 10f, y = 20f)
        val second = TouchContact(id = 7, x = 30f, y = 40f)
        val sequence = TouchSequence(
            listOf(
                TouchFrame.Down(0L, first),
                TouchFrame.PointerDown(10L, listOf(first, second), changedPointerId = 7),
                TouchFrame.Move(20L, listOf(first.copy(x = 11f), second.copy(x = 31f))),
                TouchFrame.PointerUp(30L, listOf(first, second), changedPointerId = 4),
                TouchFrame.Up(40L, second),
            ),
        )

        assertEquals(5, sequence.frames.size)
        assertEquals(20L, sequence.frames[2].elapsedMillis)
    }

    @Test
    fun sequenceRejectsPointerThatWasNotPressed() {
        val first = TouchContact(id = 0, x = 10f, y = 20f)
        val unknown = TouchContact(id = 1, x = 30f, y = 40f)

        assertThrows(IllegalArgumentException::class.java) {
            TouchSequence(
                listOf(
                    TouchFrame.Down(0L, first),
                    TouchFrame.Move(10L, listOf(unknown)),
                    TouchFrame.Up(20L, unknown),
                ),
            )
        }
    }

    @Test
    fun sequenceRejectsUnfinishedTouch() {
        assertThrows(IllegalArgumentException::class.java) {
            TouchSequence(
                listOf(
                    TouchFrame.Down(0L, TouchContact(id = 0, x = 10f, y = 20f)),
                ),
            )
        }
    }

    @Test
    fun sequenceKeepsValidatedContactSnapshot() {
        val first = TouchContact(id = 0, x = 10f, y = 20f)
        val contacts = mutableListOf(first)
        val sequence = TouchSequence(
            listOf(
                TouchFrame.Down(0L, first),
                TouchFrame.Move(10L, contacts),
                TouchFrame.Up(20L, first),
            ),
        )

        contacts += TouchContact(id = 1, x = 30f, y = 40f)

        assertEquals(1, sequence.frames[1].contacts.size)
    }
}
