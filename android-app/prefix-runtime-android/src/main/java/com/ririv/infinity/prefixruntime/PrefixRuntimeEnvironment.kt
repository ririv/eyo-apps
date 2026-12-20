package com.ririv.infinity.prefixruntime

import java.io.File

fun PrefixRuntimeManifest.applyEnvironment(
    prefix: File,
    environment: MutableMap<String, String>,
) {
    environment.forEach { (name, value) ->
        require('\u0000' !in name && '\u0000' !in value) { "环境变量包含 NUL：$name" }
    }
    this.environment.forEach { contribution ->
        when (contribution) {
            is PrefixEnvironmentContribution.Required -> require(
                !environment[contribution.name].isNullOrEmpty(),
            ) { "缺少 Prefix Runtime 必需环境变量：${contribution.name}" }
            is PrefixEnvironmentContribution.Fixed ->
                environment[contribution.name] = contribution.value
            is PrefixEnvironmentContribution.Default ->
                environment.putIfAbsent(contribution.name, contribution.value)
            is PrefixEnvironmentContribution.Path ->
                environment[contribution.name] = prefix.resolvePath(contribution.relativePath)
            is PrefixEnvironmentContribution.PrependPath -> {
                val inherited = environment[contribution.name]
                environment[contribution.name] = buildList {
                    contribution.relativePaths.forEach { path -> add(prefix.resolvePath(path)) }
                    if (!inherited.isNullOrEmpty()) add(inherited)
                }.joinToString(File.pathSeparator)
            }
        }
    }
}

private fun File.resolvePath(relativePath: String): String =
    if (relativePath == ".") canonicalPath else resolve(relativePath).canonicalPath
