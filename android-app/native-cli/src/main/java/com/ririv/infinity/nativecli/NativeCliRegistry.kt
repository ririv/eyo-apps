package com.ririv.infinity.nativecli

import android.content.Context
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object NativeCliRegistry {
    private val mutex = Mutex()
    private val environmentNamePattern = Regex("[A-Za-z_][A-Za-z0-9_]*")

    suspend fun installAll(
        context: Context,
        vararg plugins: NativeCliPlugin,
    ): CliEnvConfig = mutex.withLock {
        val plans = plugins.map { plugin -> plugin.prepare(context) }
        compilePlan(
            host = CliEnvPlan(
                owner = "android-host",
                contributions = listOf(
                    CliEnvContribution.Set("HOME", context.filesDir.absolutePath),
                    CliEnvContribution.Set("TMPDIR", context.cacheDir.absolutePath),
                ),
            ),
            plans = plans,
        )
    }

    internal fun compilePlan(
        host: CliEnvPlan,
        plans: List<CliEnvPlan>,
    ): CliEnvConfig {
        val setValues = linkedMapOf<String, String>()
        val pathValues = linkedMapOf<String, MutableList<String>>()
        val owners = mutableMapOf<String, String>()

        fun add(owner: String, contribution: CliEnvContribution) {
            require(contribution.name.matches(environmentNamePattern)) {
                "非法环境变量名：${contribution.name}"
            }
            when (contribution) {
                is CliEnvContribution.Set -> {
                    require('\u0000' !in contribution.value) {
                        "环境变量 ${contribution.name} 的值包含 NUL"
                    }
                    check(contribution.name !in pathValues) {
                        "环境变量 ${contribution.name} 由 $owner 声明为固定值，" +
                            "但已由 ${owners.getValue(contribution.name)} 声明为路径前置"
                    }
                    check(contribution.name !in setValues) {
                        "环境变量 ${contribution.name} 同时由 " +
                            "${owners.getValue(contribution.name)} 与 $owner 声明固定值"
                    }
                    setValues[contribution.name] = contribution.value
                    owners[contribution.name] = owner
                }

                is CliEnvContribution.PrependPath -> {
                    require(contribution.entries.isNotEmpty()) {
                        "路径环境变量 ${contribution.name} 必须至少包含一个目录"
                    }
                    check(contribution.name !in setValues) {
                        "环境变量 ${contribution.name} 由 $owner 声明为路径前置，" +
                            "但已由 ${owners.getValue(contribution.name)} 声明为固定值"
                    }
                    val values = pathValues.getOrPut(contribution.name) { mutableListOf() }
                    owners.putIfAbsent(contribution.name, owner)
                    contribution.entries.forEach { entry ->
                        check(
                            entry.isNotEmpty() &&
                                '\u0000' !in entry &&
                                File.pathSeparatorChar !in entry,
                        ) {
                            "环境变量 ${contribution.name} 包含非法路径：$entry"
                        }
                        if (entry !in values) values += entry
                    }
                }
            }
        }

        (listOf(host) + plans).forEach { plan ->
            require(plan.owner.isNotBlank()) { "环境变量计划必须声明 owner" }
            plan.contributions.forEach { contribution -> add(plan.owner, contribution) }
        }

        val contributions = buildList {
            setValues.forEach { (name, value) ->
                add(CliEnvContribution.Set(name, value))
            }
            pathValues.forEach { (name, entries) ->
                add(CliEnvContribution.PrependPath(name, entries.toList()))
            }
        }
        return CliEnvConfig(contributions)
    }
}
