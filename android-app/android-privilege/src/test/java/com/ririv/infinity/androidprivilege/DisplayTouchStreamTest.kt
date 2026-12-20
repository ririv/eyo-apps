package com.ririv.infinity.androidprivilege

import com.ririv.infinity.virtualdisplay.AndroidTouchEvent
import com.ririv.infinity.virtualdisplay.AndroidTouchContact
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint
import org.junit.Assert.*
import org.junit.Test

class DisplayTouchStreamTest {
    private val point = AndroidDisplayPoint(.5f, .5f)
    @Test fun rejectedDownDoesNotKeepAPointerOrInjectAnUnownedCancel() {
        val phases = mutableListOf<TouchPhase>()
        var reject = true
        val stream = DisplayTouchStream { _, _, phase, _ ->
            phases += phase
            if (reject) throw InputInjectionRejected()
        }
        assertThrows(InputInjectionRejected::class.java) { stream.touch(AndroidTouchEvent.Down(point, 1)) }
        assertTrue(stream.idle)
        stream.touch(AndroidTouchEvent.Cancel(2))
        assertEquals(listOf(TouchPhase.Down), phases)
        reject = false
        stream.touch(AndroidTouchEvent.Down(point, 3))
        stream.touch(AndroidTouchEvent.Up(point, 4))
        assertTrue(stream.idle)
        assertEquals(listOf(TouchPhase.Down, TouchPhase.Down, TouchPhase.Up), phases)
    }

    @Test fun rejectedMoveStillRequiresCancellationOfTheAcceptedDown() {
        val phases = mutableListOf<TouchPhase>()
        val stream = DisplayTouchStream { _, _, phase, _ ->
            phases += phase
            if (phase == TouchPhase.Move) throw InputInjectionRejected()
        }
        stream.touch(AndroidTouchEvent.Down(point, 1))
        assertThrows(InputInjectionRejected::class.java) { stream.touch(AndroidTouchEvent.Move(point, 2)) }
        assertFalse(stream.idle)
        stream.touch(AndroidTouchEvent.Cancel(3))
        assertTrue(stream.idle)
        assertEquals(listOf(TouchPhase.Down, TouchPhase.Move, TouchPhase.Cancel), phases)
    }

    @Test fun liftsTheFirstFingerAndKeepsTheSecondFingerActive() {
        val first = AndroidTouchContact(4, point)
        val second = AndroidTouchContact(9, AndroidDisplayPoint(.7f, .6f))
        val moved = second.copy(point = AndroidDisplayPoint(.8f, .6f))
        val frames = mutableListOf<Pair<TouchPhase, List<AndroidTouchContact>>>()
        val downTimes = mutableListOf<Long>()
        val stream = DisplayTouchStream { down, _, phase, contacts ->
            downTimes += down
            frames += phase to contacts
        }
        stream.touch(AndroidTouchEvent.Down(first, 100))
        stream.touch(AndroidTouchEvent.PointerDown(listOf(first, second), second.id, 110))
        stream.touch(AndroidTouchEvent.Move(listOf(first, moved), 120))
        stream.touch(AndroidTouchEvent.PointerUp(listOf(moved, first), first.id, 130))
        stream.touch(AndroidTouchEvent.Move(listOf(second), 140))
        stream.touch(AndroidTouchEvent.Up(second, 150))

        assertEquals(
            listOf(
                TouchPhase.Down to listOf(first),
                TouchPhase.PointerDown(1) to listOf(first, second),
                TouchPhase.Move to listOf(first, moved),
                TouchPhase.PointerUp(1) to listOf(moved, first),
                TouchPhase.Move to listOf(second),
                TouchPhase.Up to listOf(second),
            ),
            frames,
        )
        assertEquals(List(frames.size) { 100L }, downTimes)
        assertTrue(stream.idle)
    }

    @Test fun cancelsAllAcceptedContactsAndAllowsTheNextTap() {
        val first = AndroidTouchContact(2, point)
        val second = AndroidTouchContact(5, AndroidDisplayPoint(.8f, .5f))
        val frames = mutableListOf<Pair<TouchPhase, List<AndroidTouchContact>>>()
        val stream = DisplayTouchStream { _, _, phase, contacts -> frames += phase to contacts }
        stream.touch(AndroidTouchEvent.Down(first, 10))
        stream.touch(AndroidTouchEvent.PointerDown(listOf(first, second), second.id, 20))
        stream.touch(AndroidTouchEvent.Cancel(30))
        stream.touch(AndroidTouchEvent.Down(second, 40))
        stream.touch(AndroidTouchEvent.Up(second, 50))

        assertEquals(TouchPhase.Cancel to listOf(first, second), frames[2])
        assertEquals(TouchPhase.Down to listOf(second), frames[3])
        assertTrue(stream.idle)
    }
}
