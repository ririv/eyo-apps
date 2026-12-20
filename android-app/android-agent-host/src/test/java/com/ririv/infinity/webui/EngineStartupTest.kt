package com.ririv.infinity.webui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EngineStartupTest {
    @Test
    fun startupFailureIsSharedAndDoesNotAutomaticallyRetry() = runTest {
        val release = CompletableDeferred<Unit>()
        val failure = IllegalStateException("startup timed out")
        var attempts = 0
        val startup = EngineStartup<String>(backgroundScope) {
            attempts++
            release.await()
            throw failure
        }
        startup.start()
        val first = async { runCatching { startup.await() } }
        val second = async { runCatching { startup.await() } }
        runCurrent()
        assertEquals(1, attempts)
        release.complete(Unit)
        assertSame(failure, first.await().exceptionOrNull()?.cause)
        assertSame(failure, second.await().exceptionOrNull()?.cause)
        assertSame(failure, (startup.state.value as EngineStartup.Outcome.Failed).cause)
        startup.start()
        assertSame(failure, runCatching { startup.await() }.exceptionOrNull()?.cause)
        assertEquals(1, attempts)
    }

    @Test
    fun explicitRetryStartsOneFreshAttemptAndPublishesReady() = runTest {
        val secondAttempt = CompletableDeferred<String>()
        var attempts = 0
        val startup = EngineStartup(backgroundScope) {
            if (++attempts == 1) throw IllegalStateException("startup timed out")
            secondAttempt.await()
        }
        val initial = async { runCatching { startup.await() } }
        runCurrent()
        assertTrue(initial.await().exceptionOrNull() is AgentHostUnavailable)
        assertTrue(startup.retry())
        assertFalse(startup.retry())
        val ready = async { startup.await() }
        secondAttempt.complete("engine")
        runCurrent()
        assertEquals("engine", ready.await())
        assertEquals("engine", startup.readyEngine)
        assertEquals(2, attempts)
    }
}
