package com.ririv.infinity.termux

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TermuxX11WindowMonitorScriptTest {
    @Test
    fun `监控脚本符合 bash 语法`() {
        val process = ProcessBuilder("bash", "-n").start()
        process.outputStream.bufferedWriter().use { writer ->
            writer.write(TermuxX11WindowMonitorScript.source)
        }

        assertTrue("bash 语法检查超时", process.waitFor(5, TimeUnit.SECONDS))
        assertEquals(
            process.errorStream.bufferedReader().readText(),
            0,
            process.exitValue(),
        )
    }
}
