package com.ririv.infinity.androidprivilege

import com.ririv.infinity.virtualdisplay.*
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DisplayInputEngineTest {
    private class Worker : AbstractExecutorService() {
        val tasks = ArrayDeque<Runnable>()
        private var stopped = false
        override fun execute(command: Runnable) { check(!stopped); tasks.addLast(command) }
        fun run() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
        override fun shutdown() { stopped = true }
        override fun shutdownNow(): MutableList<Runnable> { stopped = true; return tasks.toMutableList().also { tasks.clear() } }
        override fun isShutdown() = stopped
        override fun isTerminated() = stopped && tasks.isEmpty()
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = isTerminated
    }
    private class Sink : DisplayInputSink {
        val events = mutableListOf<AndroidTouchEvent>()
        val keys = mutableListOf<Int>()
        var closes = 0
        var onTouch: (AndroidTouchEvent) -> Unit = {}
        override fun touch(event: AndroidTouchEvent) { onTouch(event); events += event }
        override fun key(code: Int) { keys += code }
        override fun close() { closes++ }
    }
    private class Fixture : AutoCloseable {
        val sink = Sink()
        val worker = Worker()
        var time = 1000L
        var duringPause: () -> Unit = {}
        val engine = DisplayInputEngine(sink, { time }, { time += it; duringPause() }, worker)
        fun start(input: AndroidDisplayInput) = (engine.request(AndroidInputRequest.StartAgent(input)) as AndroidInputReply.Started).id
        fun status(id: AndroidAgentOperationId) = (engine.request(AndroidInputRequest.PollAgent(id)) as AndroidInputReply.Status).value
        fun user(event: AndroidTouchEvent) = engine.request(AndroidInputRequest.User(event))
        override fun close() = engine.close()
    }
    private val from = AndroidDisplayPoint(0.2f, 0.3f)
    private val to = AndroidDisplayPoint(0.8f, 0.9f)

    @Test fun agentTapAndKeyCompleteOnTheSharedSink() = Fixture().use { f ->
        val tap = f.start(AndroidDisplayInput.Tap(from))
        assertEquals(AndroidAgentInputStatus.Running, f.status(tap))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Completed, f.status(tap))
        assertEquals(listOf(AndroidTouchEvent.Down(from, 1000), AndroidTouchEvent.Up(from, 1000)), f.sink.events)
        val key = f.start(AndroidDisplayInput.Key(4))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Completed, f.status(key))
        assertEquals(listOf(4), f.sink.keys)
    }

    @Test fun swipeUsesTheRequestedDurationAndExactEndpointIncludingLongPress() {
        for (duration in listOf(1, 16, 17, 250, 5000)) Fixture().use { f ->
            val id = f.start(AndroidDisplayInput.Swipe(from, to, duration))
            f.worker.run()
            assertEquals(AndroidAgentInputStatus.Completed, f.status(id))
            assertEquals(AndroidTouchEvent.Down(from, 1000), f.sink.events.first())
            assertEquals(AndroidTouchEvent.Up(to, 1000L + duration), f.sink.events.last())
            assertEquals(1000L + duration, f.time)
            assertTrue(f.sink.events.filterIsInstance<AndroidTouchEvent.Move>().all { it.time in 1001L..f.time })
        }
        Fixture().use { f ->
            val id = f.start(AndroidDisplayInput.Swipe(from, from, 600))
            f.worker.run()
            assertEquals(AndroidAgentInputStatus.Completed, f.status(id))
            assertEquals(AndroidTouchEvent.Up(from, 1600), f.sink.events.last())
        }
    }

    @Test fun userTakeoverCancelsAgentBeforeDownAndNeverReceivesALateAgentUp() = Fixture().use { f ->
        val id = f.start(AndroidDisplayInput.Swipe(from, to, 1000))
        f.duringPause = {
            f.duringPause = {}
            f.user(AndroidTouchEvent.Down(to, f.time))
        }
        f.worker.run()
        assertEquals(listOf(AndroidTouchEvent.Down(from, 1000), AndroidTouchEvent.Cancel(1016), AndroidTouchEvent.Down(to, 1016)), f.sink.events)
        assertEquals(AndroidAgentInputStatus.Interrupted, f.status(id))
        f.user(AndroidTouchEvent.Move(from, 1020))
        f.user(AndroidTouchEvent.Up(from, 1030))
        assertEquals(AndroidTouchEvent.Up(from, 1030), f.sink.events.last())
    }

    @Test fun userCanTakeOverBeforeTheQueuedAgentTaskHasStarted() = Fixture().use { f ->
        val id = f.start(AndroidDisplayInput.Tap(from))
        f.user(AndroidTouchEvent.Down(to, f.time))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Interrupted, f.status(id))
        assertFalse(f.sink.events.any { it is AndroidTouchEvent.Down && it.contact.point == from })
        assertTrue(f.sink.events.none { it is AndroidTouchEvent.Up })
    }

    @Test fun agentCannotEnterAnUnfinishedUserGestureAndRejectionDoesNotBreakUserInput() = Fixture().use { f ->
        f.user(AndroidTouchEvent.Down(from, 1000))
        assertTrue(f.engine.exchange(AndroidInputRequest.StartAgent(AndroidDisplayInput.Tap(to))) is AndroidInputReply.Rejected)
        f.user(AndroidTouchEvent.Move(to, 1010))
        f.user(AndroidTouchEvent.Up(to, 1020))
        assertEquals(3, f.sink.events.size)
        assertTrue(f.worker.tasks.isEmpty())
    }

    @Test fun operationResultsAreBoundedAndConcurrentAgentRequestsAreRejected() = Fixture().use { f ->
        val id = f.start(AndroidDisplayInput.Tap(from))
        assertTrue(f.engine.exchange(AndroidInputRequest.StartAgent(AndroidDisplayInput.Key(4))) is AndroidInputReply.Rejected)
        f.worker.run()
        assertTrue(f.engine.exchange(AndroidInputRequest.StartAgent(AndroidDisplayInput.Key(4))) is AndroidInputReply.Rejected)
        assertEquals(AndroidAgentInputStatus.Completed, f.status(id))
        val next = f.start(AndroidDisplayInput.Key(4))
        f.engine.request(AndroidInputRequest.CancelAgent(id))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Completed, f.status(next))
        assertEquals(listOf(4), f.sink.keys)
    }

    @Test fun explicitCancellationDoesNotReleaseASubsequentUserGesture() = Fixture().use { f ->
        val id = f.start(AndroidDisplayInput.Swipe(from, to, 1000))
        f.duringPause = {
            f.duringPause = {}
            f.engine.request(AndroidInputRequest.CancelAgent(id))
            f.user(AndroidTouchEvent.Down(to, f.time))
        }
        f.worker.run()
        f.engine.request(AndroidInputRequest.CancelAgent(id))
        assertEquals(AndroidTouchEvent.Down(to, 1016), f.sink.events.last())
        assertTrue(f.sink.events.none { it is AndroidTouchEvent.Up })
    }

    @Test fun failedInjectionCancelsItsOwnTouchAndReportsFailure() = Fixture().use { f ->
        f.sink.onTouch = { if (it is AndroidTouchEvent.Move) error("系统拒绝") }
        val id = f.start(AndroidDisplayInput.Swipe(from, to, 100))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Failed("系统拒绝"), f.status(id))
        assertTrue(f.sink.events.last() is AndroidTouchEvent.Cancel)
        assertTrue(f.sink.events.none { it is AndroidTouchEvent.Up })
        f.user(AndroidTouchEvent.Down(to, f.time))
        Unit
    }

    @Test fun systemRejectedDownReportsFailureButDoesNotWedgeTheNextOperation() = Fixture().use { f ->
        var reject = true
        val stream = DisplayTouchStream { _, _, _, _ -> if (reject) throw InputInjectionRejected() }
        f.sink.onTouch = stream::touch
        val failed = f.start(AndroidDisplayInput.Tap(from))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Failed("系统拒绝副屏输入"), f.status(failed))
        assertTrue(stream.idle)
        reject = false
        val next = f.start(AndroidDisplayInput.Tap(to))
        f.worker.run()
        assertEquals(AndroidAgentInputStatus.Completed, f.status(next))
        assertTrue(stream.idle)
    }

    @Test fun cancellationFailureStillClosesResourcesAndDoesNotGrantAnotherGesture() {
        val f = Fixture()
        f.sink.onTouch = { if (it is AndroidTouchEvent.Move || it is AndroidTouchEvent.Cancel) error("注入失败") }
        val id = f.start(AndroidDisplayInput.Swipe(from, to, 100))
        f.worker.run()
        assertTrue(f.status(id) is AndroidAgentInputStatus.SessionFailed)
        assertTrue(f.engine.exchange(AndroidInputRequest.User(AndroidTouchEvent.Down(to, f.time))) is AndroidInputReply.Rejected)
        f.close()
        assertTrue(f.worker.isShutdown)
        assertEquals(1, f.sink.closes)
    }

    @Test fun closingAnActiveGestureStopsTheWorkerAndClosesTheSinkOnce() {
        val f = Fixture()
        f.start(AndroidDisplayInput.Swipe(from, to, 1000))
        f.duringPause = { f.close() }
        f.worker.run()
        f.close()
        assertEquals(1, f.sink.closes)
        assertTrue(f.worker.isShutdown)
        assertEquals(listOf(AndroidTouchEvent.Down(from, 1000)), f.sink.events)
    }
}
