package com.ririv.infinity.termux

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxCommandStreamProtocolTest {
    @Test
    fun parsesRunningChunks() {
        val outcome = TermuxCommandStreamProtocol.parsePollOutput(
            "INFINITY_TERMUX_STREAM\nrunning\n\nb25lCg==\ndHdvCg==\n",
        )

        assertTrue(outcome is TermuxCommandPollOutcome.Running)
        outcome as TermuxCommandPollOutcome.Running
        assertArrayEquals("one\n".toByteArray(), outcome.stdout)
        assertArrayEquals("two\n".toByteArray(), outcome.stderr)
    }

    @Test
    fun parsesCompletedOnlyAfterFinalChunks() {
        val outcome = TermuxCommandStreamProtocol.parsePollOutput(
            "INFINITY_TERMUX_STREAM\ncompleted\n7\nZmluYWwK\n\n",
        )

        assertTrue(outcome is TermuxCommandPollOutcome.Completed)
        outcome as TermuxCommandPollOutcome.Completed
        assertArrayEquals("final\n".toByteArray(), outcome.stdout)
        assertArrayEquals(byteArrayOf(), outcome.stderr)
        assertEquals(7, outcome.exitCode)
    }

    @Test
    fun mapsMissingExitMarkerToFailure() {
        val outcome = TermuxCommandStreamProtocol.parsePollOutput(
            "INFINITY_TERMUX_STREAM\norphaned\n\n\n\n",
        )

        assertTrue(outcome is TermuxCommandPollOutcome.Failed)
        assertEquals(
            "Termux 命令进程已结束，但没有写入退出状态",
            (outcome as TermuxCommandPollOutcome.Failed).message,
        )
    }
}
