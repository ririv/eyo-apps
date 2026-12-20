package com.ririv.infinity.runtimeprovider.app

import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeProviderChromiumTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun reselectsAnInstalledVersionForTheTerminalWithoutDownloading() {
        val root = temporary.newFolder("chromium-x11")
        val first = "a".repeat(64)
        val second = "b".repeat(64)
        for (sha256 in listOf(first, second)) {
            val executable = root.resolve("$sha256/prefix/lib/chromium-x11/chrome")
            assertTrue(requireNotNull(executable.parentFile).mkdirs())
            assertTrue(executable.createNewFile())
            assertTrue(executable.setExecutable(true))
        }
        val chromium = RuntimeProviderChromium(root)

        for (sha256 in listOf(first, second, first)) {
            val request = RuntimeProviderRequest.ChromiumInstall("https://example.invalid/chromium.tar", sha256)
            assertTrue(chromium.install(request) is RuntimeProviderCallResult.Success)
            assertEquals(sha256, root.resolve("active-sha256").readText())
        }
    }
}
