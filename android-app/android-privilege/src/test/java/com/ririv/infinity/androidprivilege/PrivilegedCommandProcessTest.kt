package com.ririv.infinity.androidprivilege

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegedCommandProcessTest {
    @Test fun streamsSeparatedOutputAndRealExitCode() {
        val child = ProcessBuilder("/bin/sh", "-c", "printf 'sample'; printf 'err' >&2; exit 7").start()
        PrivilegedCommandProcess(child).use { process ->
            val result = collect(process)
            assertEquals("sample", result.first.toString(Charsets.UTF_8.name()))
            assertEquals("err", result.second.toString(Charsets.UTF_8.name()))
            assertEquals(7, result.third)
        }
    }

    @Test fun preservesOutputLargerThanThePollBuffer() {
        val child = ProcessBuilder("/bin/sh", "-c", "yes demo | head -c 200000").start()
        PrivilegedCommandProcess(child).use { process ->
            val result = collect(process)
            assertEquals(200000, result.first.size())
            assertEquals(0, result.third)
        }
    }

    @Test fun terminatesARunningCommand() {
        val child = ProcessBuilder("/bin/sh", "-c", "exec sleep 60").start()
        PrivilegedCommandProcess(child).use { process ->
            process.terminate()
            assertTrue(child.waitFor(3, TimeUnit.SECONDS))
            assertFalse(child.isAlive)
        }
    }

    @Test fun closingOwnerLeaseReclaimsRunningProcessAndIsIdempotent() {
        val child = ProcessBuilder("/bin/sh", "-c", "exec sleep 60").start()
        val process = PrivilegedCommandProcess(child)
        process.close()
        process.close()
        assertTrue(child.waitFor(3, TimeUnit.SECONDS))
        assertFalse(child.isAlive)
    }

    private fun collect(process: PrivilegedCommandProcess): Triple<ByteArrayOutputStream, ByteArrayOutputStream, Int> {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            when (val result = process.poll()) {
                is PrivilegedCommandProcess.Poll.Running -> {
                    stdout.write(result.stdout)
                    stderr.write(result.stderr)
                    if (result.stdout.isEmpty() && result.stderr.isEmpty()) Thread.sleep(1)
                }
                is PrivilegedCommandProcess.Poll.Completed -> {
                    stdout.write(result.stdout)
                    stderr.write(result.stderr)
                    return Triple(stdout, stderr, result.exitCode)
                }
                is PrivilegedCommandProcess.Poll.Failed -> error(result.message)
            }
        }
        error("未收到命令退出状态")
    }
}
