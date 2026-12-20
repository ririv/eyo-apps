package com.ririv.infinity.nativecli.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ririv.infinity.nativecli.NativeCliDeployer
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeCommandDispatcherTest {
    @Test
    fun fixedArgumentsArePassedBeforeUserArguments() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dispatcher = File(
            context.applicationInfo.nativeLibraryDir,
            "libruntime_command_exec.so",
        )
        assertTrue("缺少 runtime command dispatcher", dispatcher.isFile)

        val root = File(context.cacheDir, "runtime-command-dispatcher-test")
        root.deleteRecursively()
        assertTrue(root.mkdirs())
        try {
            val specs = File(root, "specs")
            assertTrue(specs.mkdirs())
            val alias = "dispatch-test"
            File(specs, alias).writeBytes(
                AndroidRuntimeCommandSpec.encode(
                    target = "/system/bin/echo",
                    fixedArguments = listOf("fixed argument"),
                ),
            )
            val command = File(root, alias)
            assertTrue(NativeCliDeployer.ensureSymlink(dispatcher, command))

            val process = ProcessBuilder(command.absolutePath, "user argument")
                .redirectErrorStream(true)
                .also { builder ->
                    builder.environment()[
                        AndroidRuntimeBundleManifestLoader.COMMAND_SPEC_DIRECTORY_ENV
                    ] = specs.absolutePath
                }
                .start()
            assertTrue("runtime command dispatcher 执行超时", process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            assertEquals(
                "fixed argument user argument",
                process.inputStream.bufferedReader().readText().trim(),
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
