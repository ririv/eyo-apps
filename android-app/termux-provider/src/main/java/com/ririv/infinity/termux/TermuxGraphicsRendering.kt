package com.ririv.infinity.termux

/** Describes how a Termux graphical process renders before its pixels enter Xwayland. */
internal sealed interface TermuxGraphicsRendering {
    val variables: Map<String, String>

    data object MesaSoftware : TermuxGraphicsRendering {
        override val variables: Map<String, String> = emptyMap()
    }

    data object AndroidVulkanCpuPresent : TermuxGraphicsRendering {
        override val variables: Map<String, String> = mapOf(
            "VK_DRIVER_FILES" to VULKAN_ICD_PATH,
            "VK_ICD_FILENAMES" to VULKAN_ICD_PATH,
            "LD_LIBRARY_PATH" to listOf(
                VULKAN_COMPAT_DIRECTORY,
                VULKAN_LIBRARY_DIRECTORY,
                ANDROID_SYSTEM_LIBRARY_DIRECTORY,
                "${TermuxEnvironmentPaths.PREFIX}/lib",
            ).joinToString(":"),
            // Xwayland 没有 DRI3；渲染仍在 Android GPU 上完成，最终帧通过 MIT-SHM 呈现。
            "MESA_VK_WSI_DEBUG" to "sw",
        )
    }
}

internal fun interface TermuxGraphicsRenderingResolver {
    fun resolve(): TermuxGraphicsRendering
}

/** Discovers the optional Vulkan runtime installed inside Termux. */
internal class InstalledTermuxGraphicsRenderingResolver(
    private val commandClient: TermuxRunCommandClient,
) : TermuxGraphicsRenderingResolver {
    override fun resolve(): TermuxGraphicsRendering {
        val result = commandClient.execute(
            executable = TermuxEnvironmentPaths.SHELL,
            arguments = buildList {
                add("-c")
                add(TERMUX_VULKAN_RUNTIME_PROBE_SCRIPT)
                add("infinity-termux-graphics-runtime-probe")
                TermuxVulkanRuntimeComponent.entries.forEach { component ->
                    add(component.token)
                    add(component.absolutePath)
                }
            },
            workingDirectory = TermuxEnvironmentPaths.HOME,
            timeoutSeconds = PROBE_TIMEOUT_SECONDS,
        )
        check(!result.stdoutTruncated && !result.stderrTruncated) {
            "Termux 图形运行时探测输出被截断"
        }
        check(result.exitCode == 0) {
            val detail = result.stderr.trim().ifEmpty { "退出码 ${result.exitCode}" }
            "Termux 图形运行时探测失败：$detail"
        }

        return when (val detection = detectTermuxVulkanRuntime(result.stdout)) {
            TermuxVulkanRuntimeDetection.NotInstalled -> TermuxGraphicsRendering.MesaSoftware
            TermuxVulkanRuntimeDetection.Ready ->
                TermuxGraphicsRendering.AndroidVulkanCpuPresent
            is TermuxVulkanRuntimeDetection.Incomplete -> error(
                "Termux Vulkan 图形运行时不完整，缺少：" +
                    detection.missing.joinToString { it.displayName },
            )
        }
    }

    private companion object {
        const val PROBE_TIMEOUT_SECONDS = 20L
    }
}

/** 探测组件是否存在；未安装任何组件也是成功的探测结果。 */
internal val TERMUX_VULKAN_RUNTIME_PROBE_SCRIPT = """
    while [ "${'$'}#" -gt 0 ]; do
        token=${'$'}1
        path=${'$'}2
        shift 2
        [ -e "${'$'}path" ] && printf '%s\n' "${'$'}token"
    done
    # while 会继承最后一次组件检查的状态；显式归零，避免“未安装”被误判为探测失败。
    exit 0
""".trimIndent()

internal enum class TermuxVulkanRuntimeComponent(
    val token: String,
    val displayName: String,
    relativePath: String,
) {
    PackageManifest("manifest", "运行时包清单", "runtime.json"),
    Driver("driver", "Vulkan 驱动包装层", "lib/libvulkan_wrapper.so"),
    NativeWindowCompat("native-window", "NativeWindow 兼容库", "compat/libnativewindow.so"),
    BinderNdk("binder-ndk", "系统 Binder NDK 入口", "compat/libbinder_ndk.so"),
    IcdManifest("icd", "Vulkan ICD 清单", "share/vulkan/icd.d/wrapper_icd.json"),
    ;

    val absolutePath: String = "$VULKAN_RUNTIME_ROOT/$relativePath"

    companion object {
        fun fromToken(token: String): TermuxVulkanRuntimeComponent? =
            entries.firstOrNull { it.token == token }
    }
}

internal sealed interface TermuxVulkanRuntimeDetection {
    data object NotInstalled : TermuxVulkanRuntimeDetection

    data object Ready : TermuxVulkanRuntimeDetection

    data class Incomplete(
        val missing: Set<TermuxVulkanRuntimeComponent>,
    ) : TermuxVulkanRuntimeDetection
}

internal fun detectTermuxVulkanRuntime(stdout: String): TermuxVulkanRuntimeDetection {
    val present = stdout.lineSequence()
        .filter(String::isNotBlank)
        .map { token ->
            requireNotNull(TermuxVulkanRuntimeComponent.fromToken(token)) {
                "Termux 图形运行时探测返回未知组件：$token"
            }
        }
        .toSet()
    val all = TermuxVulkanRuntimeComponent.entries.toSet()
    return when {
        present.isEmpty() -> TermuxVulkanRuntimeDetection.NotInstalled
        present == all -> TermuxVulkanRuntimeDetection.Ready
        else -> TermuxVulkanRuntimeDetection.Incomplete(all - present)
    }
}

private const val VULKAN_RUNTIME_ROOT =
    "${TermuxEnvironmentPaths.PREFIX}/lib/infinity-vulkan-runtime"
private const val VULKAN_LIBRARY_DIRECTORY = "$VULKAN_RUNTIME_ROOT/lib"
private const val VULKAN_COMPAT_DIRECTORY = "$VULKAN_RUNTIME_ROOT/compat"
private const val VULKAN_ICD_PATH =
    "$VULKAN_RUNTIME_ROOT/share/vulkan/icd.d/wrapper_icd.json"
private const val ANDROID_SYSTEM_LIBRARY_DIRECTORY = "/system/lib64"
