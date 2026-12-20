package com.ririv.infinity.displaypane

import com.ririv.infinity.virtualdisplay.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.coroutines.async
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeDisplayTouchTest {
    private val geometry = AndroidDisplayGeometry("content", AndroidDisplayInfo(9, 1080, 1920))
    private val point = AndroidDisplayPoint(0.5f, 0.5f)
    private class Session : AndroidInputSession {
        val events = mutableListOf<AndroidTouchEvent>()
        var closes = 0
        override fun exchange(request: AndroidInputRequest): AndroidInputReply {
            events += (request as AndroidInputRequest.User).event
            return AndroidInputReply.Accepted
        }
        override fun close() { closes++ }
    }

    @Test fun readinessWaitsForHandshakeAndReusesThePreparedSession() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        var opens = 0
        val touch = RealtimeDisplayTouch(backgroundScope, { opens++; Session() }, { true }, { throw it }, dispatcher)
        try {
            val waiting = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { touch.awaitReady(geometry) }
            assertFalse(waiting.isCompleted)
            assertEquals(0, opens)
            runCurrent()
            waiting.await()
            touch.awaitReady(geometry)
            assertEquals(1, opens)
        } finally { touch.stop(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun failedHandshakeDoesNotReportReadiness() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val failure = IllegalStateException("握手失败")
        val errors = mutableListOf<Exception>()
        val touch = RealtimeDisplayTouch(backgroundScope, { throw failure }, { true }, errors::add, dispatcher)
        try {
            val waiting = async { runCatching { touch.awaitReady(geometry) } }
            runCurrent()
            val reported = waiting.await().exceptionOrNull()
            assertTrue(reported is IllegalStateException)
            assertEquals(failure.message, reported?.message)
            assertEquals(listOf(failure.message), errors.map { it.message })
        } finally { touch.stop(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun stoppingBeforeHandshakeCancelsTheReadinessWait() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        var opens = 0
        val touch = RealtimeDisplayTouch(backgroundScope, { opens++; Session() }, { true }, { throw it }, dispatcher)
        try {
            val waiting = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                runCatching { touch.awaitReady(geometry) }
            }
            touch.stop()
            runCurrent()
            assertTrue(waiting.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertEquals(0, opens)
        } finally { touch.stop(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun downAndMoveAreDeliveredWhileTheFingerIsStillPressed() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val session = Session()
        val errors = mutableListOf<Exception>()
        val touch = RealtimeDisplayTouch(backgroundScope, { session }, { true }, errors::add, dispatcher)
        try {
            touch.prepare(geometry)
            touch.send(AndroidTouchEvent.Down(point, 10))
            runCurrent()
            assertEquals(listOf(AndroidTouchEvent.Down(point, 10)), session.events)
            repeat(1000) { touch.send(AndroidTouchEvent.Move(point, 11L + it)) }
            runCurrent()
            assertEquals(AndroidTouchEvent.Move(point, 1010), session.events.last())
            assertEquals(2, session.events.size)
            touch.send(AndroidTouchEvent.Up(point, 1011))
            touch.send(AndroidTouchEvent.Down(point, 1012))
            touch.send(AndroidTouchEvent.Cancel(1013))
            runCurrent()
            assertEquals(listOf(AndroidTouchEvent.Up(point, 1011), AndroidTouchEvent.Down(point, 1012), AndroidTouchEvent.Cancel(1013)), session.events.takeLast(3))
            assertTrue(errors.isEmpty())
        } finally { touch.stop(); runCurrent(); Dispatchers.resetMain() }
        assertEquals(1, session.closes)
    }

    @Test fun geometryChangeCancelsTheSessionWithoutSendingQueuedInput() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val session = Session()
        val errors = mutableListOf<Exception>()
        val touch = RealtimeDisplayTouch(backgroundScope, { session }, { false }, errors::add, dispatcher)
        try {
            touch.prepare(geometry)
            touch.send(AndroidTouchEvent.Down(point, 10))
            runCurrent()
            assertTrue(session.events.isEmpty())
            assertEquals(1, errors.size)
            assertEquals(1, session.closes)
        } finally { touch.stop(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun sameGeometryReusesTheConnectionButNewGeometryClosesIt() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val sessions = mutableListOf<Session>()
        val touch = RealtimeDisplayTouch(backgroundScope, { Session().also(sessions::add) }, { true }, { throw it }, dispatcher)
        try {
            touch.prepare(geometry)
            runCurrent()
            touch.prepare(geometry)
            runCurrent()
            assertEquals(1, sessions.size)
            touch.prepare(AndroidDisplayGeometry("rotated", AndroidDisplayInfo(9, 1920, 1080)))
            runCurrent()
            assertEquals(2, sessions.size)
            assertEquals(1, sessions.first().closes)
        } finally { touch.stop(); runCurrent(); Dispatchers.resetMain() }
    }
}
