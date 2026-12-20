package com.ririv.infinity.displaypane

import com.ririv.infinity.virtualdisplay.*
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.*
import org.junit.Test

class AndroidAgentInputTest {
    private class Session : AndroidInputSession {
        val requests = Collections.synchronizedList(mutableListOf<AndroidInputRequest>())
        val id = AndroidAgentOperationId(1)
        var poll: () -> AndroidAgentInputStatus = { AndroidAgentInputStatus.Completed }
        var start: () -> Unit = {}
        var cancel: () -> AndroidInputReply = { AndroidInputReply.Accepted }
        override fun exchange(request: AndroidInputRequest): AndroidInputReply {
            requests += request
            return when (request) {
                is AndroidInputRequest.StartAgent -> { start(); AndroidInputReply.Started(id) }
                is AndroidInputRequest.PollAgent -> AndroidInputReply.Status(poll())
                is AndroidInputRequest.CancelAgent -> cancel()
                is AndroidInputRequest.User -> error("Agent 不能伪装用户实时事件")
            }
        }
        override fun close() = Unit
    }
    private val swipe = AndroidDisplayInput.Swipe(AndroidDisplayPoint(0f, 0f), AndroidDisplayPoint(1f, 1f), 250)

    @Test fun sendsOneCompleteGestureAndReleasesTheResultAfterCompletion() = runTest {
        val session = Session()
        var polls = 0
        session.poll = { if (++polls == 1) AndroidAgentInputStatus.Running else AndroidAgentInputStatus.Completed }
        var deliveries = 0
        executeAndroidAgentInput(session, swipe, StandardTestDispatcher(testScheduler), onAccepted = {
            assertEquals(listOf(AndroidInputRequest.StartAgent(swipe)), session.requests)
            deliveries++
        })
        assertEquals(1, deliveries)
        assertEquals(AndroidInputRequest.StartAgent(swipe), session.requests.first())
        assertEquals(1, session.requests.filterIsInstance<AndroidInputRequest.StartAgent>().size)
        assertEquals(AndroidInputRequest.CancelAgent(session.id), session.requests.last())
    }

    @Test fun userTakeoverIsReportedAsInterruptionInsteadOfSuccessfulCompletion() = runTest {
        val session = Session()
        session.poll = { AndroidAgentInputStatus.Interrupted }
        val failure = runCatching { executeAndroidAgentInput(session, swipe, StandardTestDispatcher(testScheduler)) }.exceptionOrNull()
        assertTrue(failure?.message?.contains("用户接管") == true)
        assertFalse(failure is AndroidInputSessionFailure)
        assertEquals(AndroidInputRequest.CancelAgent(session.id), session.requests.last())
    }

    @Test fun cancellationWhileStartIsInFlightStillRetrievesAndCancelsTheAcceptedOperation() = runTest {
        val session = Session()
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        session.start = { entered.complete(Unit); check(release.await(5, TimeUnit.SECONDS)) }
        val job = launch {
            executeAndroidAgentInput(session, swipe, onAccepted = { fail("已取消的操作不能显示指针") })
        }
        entered.await()
        job.cancel()
        release.countDown()
        job.join()
        assertEquals(listOf(AndroidInputRequest.StartAgent(swipe), AndroidInputRequest.CancelAgent(session.id)), session.requests)
    }

    @Test fun timedOutOperationsAreExplicitlyCancelled() = runTest {
        val session = Session()
        session.poll = { AndroidAgentInputStatus.Running }
        val failure = runCatching { executeAndroidAgentInput(session, swipe, StandardTestDispatcher(testScheduler)) }.exceptionOrNull()
        assertTrue(failure is TimeoutCancellationException)
        assertEquals(AndroidInputRequest.CancelAgent(session.id), session.requests.last())
    }

    @Test fun cleanupFailureDoesNotHideTheOriginalInjectionFailure() = runTest {
        val session = Session()
        session.poll = { AndroidAgentInputStatus.Failed("注入失败") }
        session.cancel = { AndroidInputReply.Rejected("连接已关闭") }
        val failure = runCatching { executeAndroidAgentInput(session, swipe, StandardTestDispatcher(testScheduler)) }.exceptionOrNull()
        assertTrue(failure?.message?.contains("注入失败") == true)
        assertTrue(failure?.message?.contains("连接已关闭") == true)
    }

    @Test fun failedSessionKeepsItsTypeEvenWhenCleanupAlsoFails() = runTest {
        val session = Session()
        session.poll = { AndroidAgentInputStatus.SessionFailed("取消被拒绝") }
        session.cancel = { AndroidInputReply.Rejected("通道已关闭") }
        val failure = runCatching { executeAndroidAgentInput(session, swipe, StandardTestDispatcher(testScheduler)) }.exceptionOrNull()
        assertTrue(failure is AndroidInputSessionFailure)
        assertTrue(failure?.message?.contains("取消被拒绝") == true)
        assertTrue(failure?.message?.contains("通道已关闭") == true)
        assertEquals(1, session.requests.filterIsInstance<AndroidInputRequest.StartAgent>().size)
    }
}
