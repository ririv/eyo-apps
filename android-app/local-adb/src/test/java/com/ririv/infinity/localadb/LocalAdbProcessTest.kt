package com.ririv.infinity.localadb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.*
import org.junit.Test

class LocalAdbProcessTest {
    @Test fun requestsReuseOneProcessAndCloseOnlyOnce() {
        val timer = Executors.newSingleThreadScheduledExecutor()
        val output = ByteArrayOutputStream()
        var closes = 0
        val process = LocalAdbProcess(ByteArrayInputStream(byteArrayOf(7, 8)), output, timer) { closes++ }
        try {
            assertEquals(7, process.request(1000) { input, stream -> stream.write(1); input.read() })
            assertEquals(8, process.request(1000) { input, stream -> stream.write(2); input.read() })
            assertArrayEquals(byteArrayOf(1, 2), output.toByteArray())
            process.close()
            process.close()
            assertEquals(1, closes)
        } finally { process.close(); timer.shutdownNow() }
    }

    @Test fun timeoutClosesTheStreamAndDoesNotReportALateResultAsSuccess() {
        val timer = Executors.newSingleThreadScheduledExecutor()
        val closed = CountDownLatch(1)
        val process = LocalAdbProcess(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), timer) { closed.countDown() }
        try {
            assertThrows(TimeoutException::class.java) {
                process.request(10) { _, _ ->
                    assertTrue(closed.await(2, TimeUnit.SECONDS))
                    "迟到的响应"
                }
            }
            assertThrows(IllegalStateException::class.java) { process.request(1000) { _, _ -> Unit } }
        } finally { process.close(); timer.shutdownNow() }
    }
}
