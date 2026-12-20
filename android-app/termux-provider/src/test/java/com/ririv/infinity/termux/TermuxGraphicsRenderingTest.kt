package com.ririv.infinity.termux

import org.junit.Assert.assertEquals
import org.junit.Test

class TermuxGraphicsRenderingTest {
    @Test
    fun `Shell 探测在运行时未安装时成功完成`() {
        val process = ProcessBuilder(
            "sh",
            "-c",
            TERMUX_VULKAN_RUNTIME_PROBE_SCRIPT,
            "infinity-termux-graphics-runtime-probe",
            "manifest",
            "/definitely/not-installed/infinity-vulkan-runtime.json",
        ).start()

        assertEquals("", process.inputStream.bufferedReader().readText())
        assertEquals(0, process.waitFor())
    }

    @Test
    fun `没有安装运行时时使用软件渲染`() {
        assertEquals(
            TermuxVulkanRuntimeDetection.NotInstalled,
            detectTermuxVulkanRuntime(""),
        )
    }

    @Test
    fun `所有组件存在时启用 Vulkan 运行时`() {
        val stdout = TermuxVulkanRuntimeComponent.entries
            .joinToString(separator = "\n", postfix = "\n") { it.token }

        assertEquals(
            TermuxVulkanRuntimeDetection.Ready,
            detectTermuxVulkanRuntime(stdout),
        )
    }

    @Test
    fun `部分安装会明确返回缺失组件`() {
        val present = setOf(
            TermuxVulkanRuntimeComponent.Driver,
            TermuxVulkanRuntimeComponent.IcdManifest,
        )
        val detection = detectTermuxVulkanRuntime(
            present.joinToString(separator = "\n") { it.token },
        )

        assertEquals(
            TermuxVulkanRuntimeDetection.Incomplete(
                TermuxVulkanRuntimeComponent.entries.toSet() - present,
            ),
            detection,
        )
    }
}
