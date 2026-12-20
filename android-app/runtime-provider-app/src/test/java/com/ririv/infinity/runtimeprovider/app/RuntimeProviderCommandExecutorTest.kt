package com.ririv.infinity.runtimeprovider.app

import com.ririv.infinity.prefixruntime.InstalledPrefixRuntime
import com.ririv.infinity.prefixruntime.PrefixEnvironmentContribution
import com.ririv.infinity.prefixruntime.PrefixRuntimeManifest
import com.ririv.infinity.prefixruntime.PrefixRuntimeProcessAdapter
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDisplay
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderSessionId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeProviderCommandExecutorTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun executesArgvInsidePrefixEnvironment() {
        val runtime = runtime()
        val executable = runtime.prefix.resolve("bin/probe").also { file ->
            file.parentFile?.mkdirs()
            file.writeText("#!/bin/sh\nprintf '%s:%s:%s' \"\$VALUE\" \"\$1\" \"\$PWD\"\n")
            assertTrue(file.setExecutable(true))
        }
        val home = runtime.prefix.resolve("home")

        val result = RuntimeProviderCommandExecutor(runtime = { runtime }).execute(
            RuntimeProviderRequest.CommandExec(
                program = executable.name,
                arguments = listOf("argument"),
                environment = mapOf("VALUE" to "explicit"),
            ),
        ) as RuntimeProviderCallResult.Success

        val response = JSONObject(result.resultJson)
        assertEquals(0, response.getInt("exitCode"))
        assertEquals("explicit:argument:${home.canonicalPath}", response.getString("stdout"))
        assertEquals("", response.getString("stderr"))
    }

    @Test
    fun refusesDisplayIntentUntilDisplayLaunchIsImplemented() {
        val result = RuntimeProviderCommandExecutor(::runtime).execute(
            RuntimeProviderRequest.CommandExec(
                program = "probe",
                display = RuntimeProviderDisplay.Session(RuntimeProviderSessionId("display-a")),
            ),
        )

        assertTrue(result is RuntimeProviderCallResult.Failure)
        assertEquals(-32001, (result as RuntimeProviderCallResult.Failure).code)
    }

    private fun runtime(): InstalledPrefixRuntime {
        val root = temporary.newFolder()
        val prefix = root.resolve("prefix").also { it.mkdirs() }
        return InstalledPrefixRuntime(
            identity = "test",
            root = root,
            prefix = prefix,
            manifest = PrefixRuntimeManifest(
                targetOs = "android",
                targetArch = "aarch64",
                prefixRoot = "prefix",
                environment = listOf(
                    PrefixEnvironmentContribution.PrependPath("PATH", listOf("bin")),
                ),
                processAdapter = PrefixRuntimeProcessAdapter("bin/exec-server", emptyList()),
            ),
        )
    }
}
