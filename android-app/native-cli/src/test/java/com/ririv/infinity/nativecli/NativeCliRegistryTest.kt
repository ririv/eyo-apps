package com.ririv.infinity.nativecli

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeCliRegistryTest {
    @Test
    fun `环境计划显式覆盖固定值并保留继承路径`() {
        val environment = mutableMapOf(
            "HOME" to "/inherited/home",
            "PATH" to "/system/bin",
        )
        CliEnvConfig(
            listOf(
                CliEnvContribution.Set("HOME", "/runtime/home"),
                CliEnvContribution.PrependPath("PATH", listOf("/runtime/bin", "/tools/bin")),
            ),
        ).applyTo(environment)

        assertEquals("/runtime/home", environment["HOME"])
        assertEquals(
            listOf("/runtime/bin", "/tools/bin", "/system/bin").joinToString(File.pathSeparator),
            environment["PATH"],
        )
    }

    @Test
    fun `路径贡献按声明顺序组合并去重`() {
        val config = NativeCliRegistry.compilePlan(
            host = CliEnvPlan("host", emptyList()),
            plans = listOf(
                CliEnvPlan(
                    owner = "runtime",
                    contributions = listOf(
                        CliEnvContribution.PrependPath("PATH", listOf("/app/bin")),
                        CliEnvContribution.PrependPath("PATH", listOf("/app/bin", "/runtime/bin")),
                    ),
                ),
            ),
        )

        assertEquals(
            listOf(CliEnvContribution.PrependPath("PATH", listOf("/app/bin", "/runtime/bin"))),
            config.contributions,
        )
    }

    @Test
    fun `runtime bundle 与独立插件可以共同贡献动态库路径`() {
        val config = NativeCliRegistry.compilePlan(
            host = CliEnvPlan("host", emptyList()),
            plans = listOf(
                CliEnvPlan(
                    "runtime-bundle",
                    listOf(CliEnvContribution.PrependPath("LD_LIBRARY_PATH", listOf("/native"))),
                ),
                CliEnvPlan(
                    "bun",
                    listOf(
                        CliEnvContribution.PrependPath(
                            "LD_LIBRARY_PATH",
                            listOf("/native", "/bun/runtime"),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(
            listOf(
                CliEnvContribution.PrependPath(
                    "LD_LIBRARY_PATH",
                    listOf("/native", "/bun/runtime"),
                ),
            ),
            config.contributions,
        )
    }

    @Test
    fun `固定环境变量不允许多个组件共同声明`() {
        assertThrows(IllegalStateException::class.java) {
            NativeCliRegistry.compilePlan(
                host = CliEnvPlan("host", emptyList()),
                plans = listOf(
                    CliEnvPlan("one", listOf(CliEnvContribution.Set("RUNTIME_HOME", "/one"))),
                    CliEnvPlan("two", listOf(CliEnvContribution.Set("RUNTIME_HOME", "/two"))),
                ),
            )
        }
    }

    @Test
    fun `同一变量不能同时使用固定值和路径前置`() {
        assertThrows(IllegalStateException::class.java) {
            NativeCliRegistry.compilePlan(
                host = CliEnvPlan("host", emptyList()),
                plans = listOf(
                    CliEnvPlan(
                        owner = "runtime",
                        contributions = listOf(
                            CliEnvContribution.Set("PATH", "/fixed"),
                            CliEnvContribution.PrependPath("PATH", listOf("/runtime/bin")),
                        ),
                    ),
                ),
            )
        }
    }

    @Test
    fun `拒绝非法环境变量名`() {
        assertThrows(IllegalArgumentException::class.java) {
            NativeCliRegistry.compilePlan(
                host = CliEnvPlan("host", emptyList()),
                plans = listOf(
                    CliEnvPlan("runtime", listOf(CliEnvContribution.Set("BAD-NAME", "value"))),
                ),
            )
        }
    }

    @Test
    fun `路径贡献不能是空列表`() {
        assertThrows(IllegalArgumentException::class.java) {
            NativeCliRegistry.compilePlan(
                host = CliEnvPlan("host", emptyList()),
                plans = listOf(
                    CliEnvPlan("runtime", listOf(CliEnvContribution.PrependPath("PATH", emptyList()))),
                ),
            )
        }
    }
}
