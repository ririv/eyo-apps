package com.ririv.infinity.nativecli

import java.io.File

sealed interface CliEnvContribution {
    val name: String

    data class Set(
        override val name: String,
        val value: String,
    ) : CliEnvContribution

    data class PrependPath(
        override val name: String,
        val entries: List<String>,
    ) : CliEnvContribution
}

data class CliEnvPlan(
    val owner: String,
    val contributions: List<CliEnvContribution>,
)

data class CliEnvConfig(
    val contributions: List<CliEnvContribution>,
) {
    fun applyTo(environment: MutableMap<String, String>) {
        contributions.forEach { contribution ->
            when (contribution) {
                is CliEnvContribution.Set -> {
                    environment[contribution.name] = contribution.value
                }

                is CliEnvContribution.PrependPath -> {
                    val inherited = environment[contribution.name]
                    environment[contribution.name] =
                        buildList {
                            addAll(contribution.entries)
                            if (!inherited.isNullOrEmpty()) add(inherited)
                        }.joinToString(File.pathSeparator)
                }
            }
        }
    }
}
