package com.ririv.infinity.pythonsdk

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.pythonsdk.runtime.jni.PythonRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PythonRuntimeSmokeTest {
    @Test
    fun runFilePrintsOutput() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scriptDir = File(context.filesDir, "python-tests")
        scriptDir.mkdirs()
        val scriptFile = File(scriptDir, "hello.py")
        scriptFile.writeText("print('hello from python')\n")

        val result = PythonRuntime.runFile(context, scriptFile.absolutePath)

        assertEquals(0, result.exitCode)
        assertTrue(result.stdout.contains("hello from python"))
        assertEquals("", result.stderr)
    }

    @Test
    fun runFileUsesArgsEnvAndCwd() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workDir = File(context.filesDir, "python-tests-cwd")
        workDir.mkdirs()
        val scriptFile = File(workDir, "argv_env.py")
        scriptFile.writeText(
            """
            import os
            import sys
            print("argv=" + "|".join(sys.argv))
            print("env=" + os.environ.get("PYTHON_TEST_FLAG", ""))
            print("cwd=" + os.getcwd())
            """.trimIndent() + "\n"
        )

        val result = PythonRuntime.runFile(
            context,
            scriptFile.absolutePath,
            args = listOf("alpha", "beta"),
            env = mapOf("PYTHON_TEST_FLAG" to "enabled"),
            cwd = workDir.absolutePath
        )

        assertEquals(0, result.exitCode)
        assertTrue(result.stdout.contains("argv=${scriptFile.absolutePath}|alpha|beta"))
        assertTrue(result.stdout.contains("env=enabled"))
        assertTrue(result.stdout.contains("cwd=${workDir.absolutePath}"))
        assertEquals("", result.stderr)
    }
}
