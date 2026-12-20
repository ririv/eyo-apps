package com.ririv.infinity.prefixruntime

import org.json.JSONArray
import org.json.JSONObject

sealed interface PrefixEnvironmentContribution {
    val name: String

    data class Required(override val name: String) : PrefixEnvironmentContribution
    data class Fixed(override val name: String, val value: String) : PrefixEnvironmentContribution
    data class Default(override val name: String, val value: String) : PrefixEnvironmentContribution
    data class Path(override val name: String, val relativePath: String) : PrefixEnvironmentContribution
    data class PrependPath(
        override val name: String,
        val relativePaths: List<String>,
    ) : PrefixEnvironmentContribution
}

data class PrefixRuntimeProcessAdapter(
    val executable: String,
    val arguments: List<String>,
)

data class PrefixRuntimeManifest(
    val targetOs: String,
    val targetArch: String,
    val prefixRoot: String,
    val environment: List<PrefixEnvironmentContribution>,
    val processAdapter: PrefixRuntimeProcessAdapter,
) {
    companion object {
        fun parse(json: String): PrefixRuntimeManifest {
            val root = JSONObject(json)
            root.requireKeys(
                "schema_version",
                "layout",
                "target",
                "roots",
                "packages",
                "commands",
                "environment",
                "process_adapter",
            )
            require(root.getInt("schema_version") == 1) { "Prefix Runtime schema 必须为 1" }
            require(root.getString("layout") == "prefix") { "Prefix Runtime layout 必须为 prefix" }
            val target = root.getJSONObject("target").also { it.requireKeys("os", "arch") }
            val roots = root.getJSONObject("roots").also { it.requireKeys("prefix") }
            root.getJSONArray("packages")
            root.getJSONObject("commands")
            val environment = parseEnvironment(root.getJSONObject("environment"))
            val adapter = parseProcessAdapter(root.getJSONObject("process_adapter"))
            return PrefixRuntimeManifest(
                targetOs = target.getString("os"),
                targetArch = target.getString("arch"),
                prefixRoot = roots.getString("prefix").requireRelativePath(),
                environment = environment,
                processAdapter = adapter,
            )
        }

        private fun parseEnvironment(value: JSONObject): List<PrefixEnvironmentContribution> {
            value.requireKeys("required", "fixed", "defaults", "paths", "prepend_paths")
            return buildList {
                value.getJSONArray("required").strings().forEach { name ->
                    add(PrefixEnvironmentContribution.Required(name.requireEnvironmentName()))
                }
                value.getJSONObject("fixed").entries().forEach { (name, item) ->
                    add(PrefixEnvironmentContribution.Fixed(name.requireEnvironmentName(), item as String))
                }
                value.getJSONObject("defaults").entries().forEach { (name, item) ->
                    add(PrefixEnvironmentContribution.Default(name.requireEnvironmentName(), item as String))
                }
                value.getJSONObject("paths").entries().forEach { (name, item) ->
                    val path = item as JSONObject
                    path.requireKeys("prefix")
                    add(
                        PrefixEnvironmentContribution.Path(
                            name.requireEnvironmentName(),
                            path.getString("prefix").requireRelativePath(allowDot = true),
                        ),
                    )
                }
                value.getJSONObject("prepend_paths").entries().forEach { (name, item) ->
                    val paths = (item as JSONArray).objects().map { path ->
                        path.requireKeys("prefix")
                        path.getString("prefix").requireRelativePath(allowDot = true)
                    }
                    require(paths.isNotEmpty()) { "Prefix Runtime prepend_paths 不能为空：$name" }
                    add(PrefixEnvironmentContribution.PrependPath(name.requireEnvironmentName(), paths))
                }
            }.also { contributions ->
                val names = contributions.map(PrefixEnvironmentContribution::name)
                require(names.size == names.toSet().size) { "Prefix Runtime 环境变量语义冲突" }
            }
        }

        private fun parseProcessAdapter(value: JSONObject): PrefixRuntimeProcessAdapter {
            value.requireKeys(
                "required_component",
                "provided_by",
                "executable",
                "arguments",
                "transport",
                "process_start_method",
                "thread_id_field",
                "wayland_fd_environment",
            )
            require(value.getString("required_component") == "exec-server")
            require(value.getString("provided_by") == "provider")
            require(value.getString("transport") == "stdio")
            require(value.getString("process_start_method") == "process/start")
            require(value.getString("thread_id_field") == "metadata.threadId")
            require(value.getString("wayland_fd_environment") == "WAYLAND_SOCKET")
            val executable = value.getString("executable").requireRelativePath()
            require(executable == "bin/exec-server")
            val arguments = value.getJSONArray("arguments").strings()
            require(arguments == listOf("--listen", "stdio"))
            return PrefixRuntimeProcessAdapter(
                executable = executable,
                arguments = arguments,
            )
        }
    }
}

private fun JSONObject.requireKeys(vararg expected: String) {
    val actual = keys().asSequence().toSet()
    require(actual == expected.toSet()) {
        "JSON 字段不匹配：缺少=${expected.toSet() - actual}，额外=${actual - expected.toSet()}"
    }
}

private fun JSONObject.entries(): List<Pair<String, Any>> =
    keys().asSequence().sorted().map { key -> key to get(key) }.toList()

private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)

private fun String.requireEnvironmentName(): String = also {
    require(matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) { "非法环境变量名：$this" }
}

internal fun String.requireRelativePath(allowDot: Boolean = false): String = also {
    require(isNotEmpty() && !startsWith('/') && '\\' !in this) { "非法 Prefix 相对路径：$this" }
    val parts = split('/')
    require(parts.none(String::isEmpty) && ".." !in parts) { "非法 Prefix 相对路径：$this" }
    require(allowDot || this != ".") { "Prefix 相对路径不能指向根：$this" }
    require(parts.all { part -> part == "." || part.matches(Regex("[^/]+")) }) {
        "非法 Prefix 相对路径：$this"
    }
}
