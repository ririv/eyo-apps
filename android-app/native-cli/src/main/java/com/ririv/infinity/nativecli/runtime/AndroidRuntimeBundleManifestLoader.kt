package com.ririv.infinity.nativecli.runtime

import android.content.Context
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

object AndroidRuntimeBundleManifestLoader {
    const val MANIFEST_ASSET_PATH = "rivetoo-runtime/runtime-bundle.json"
    const val COMMAND_SPEC_DIRECTORY_ENV = "INFINITY_RUNTIME_COMMAND_SPEC_DIR"
    private const val SCHEMA_VERSION = 1
    private val declaredNamePattern = Regex("[A-Za-z0-9][A-Za-z0-9._+-]*")
    private val environmentNamePattern = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val contentSha256Pattern = Regex("[0-9a-f]{64}")
    private val sourceSha256Pattern = Regex("[0-9a-fA-F]{64}")

    fun load(context: Context): LoadedAndroidRuntimeBundle {
        val text = context.assets.open(MANIFEST_ASSET_PATH).use { input ->
            input.bufferedReader().readText()
        }
        return parse(text)
    }

    internal fun parse(text: String): LoadedAndroidRuntimeBundle {
        val root = JSONObject(text).requireOnlyKeys(
            "schema_version",
            "content_sha256",
            "target",
            "format",
            "roots",
            "components",
            "native",
            "assets",
            "runtime_links",
            "commands",
            "environment",
        )
        val schemaVersion = root.getInt("schema_version")
        require(schemaVersion == SCHEMA_VERSION) {
            "不支持的 Android runtime manifest 版本：$schemaVersion"
        }
        val target = parseTarget(root.getJSONObject("target"))
        val manifest = AndroidRuntimeBundleManifest(
            schemaVersion = schemaVersion,
            contentIdentity = parseContentIdentity(root.getString("content_sha256")),
            target = target,
            format = parseFormat(root.getJSONObject("format")),
            roots = parseRoots(root.getJSONObject("roots"), target),
            components = root.getJSONArray("components").mapObjects(::parseComponent),
            nativeFiles = root.getJSONArray("native").mapObjects(::parseNativeFile),
            assets = root.getJSONArray("assets").mapObjects(::parseAsset),
            runtimeLinks = root.getJSONArray("runtime_links").mapObjects(::parseRuntimeLink),
            commands = root.getJSONArray("commands").mapObjects(::parseCommand),
            environment = parseEnvironment(root.getJSONObject("environment")),
        )
        validate(manifest)
        return LoadedAndroidRuntimeBundle(
            manifest = manifest,
            installationIdentity = RuntimeBundleInstallationIdentity.Sha256(
                sha256(text.toByteArray(Charsets.UTF_8)),
            ),
        )
    }

    private fun parseContentIdentity(value: String): RuntimeBundleContentIdentity.Sha256 {
        require(value.matches(contentSha256Pattern)) {
            "非法 runtime bundle 内容 SHA-256：$value"
        }
        return RuntimeBundleContentIdentity.Sha256(value)
    }

    private fun parseTarget(json: JSONObject): RuntimeBundleTarget.Android {
        json.requireOnlyKeys("android")
        val android = json.getJSONObject("android").requireOnlyKeys("abi", "api_level")
        val abi = android.getString("abi")
        require(abi.matches(declaredNamePattern)) { "非法 Android ABI：$abi" }
        val apiLevel = android.getInt("api_level")
        require(apiLevel >= 26) { "Android runtime 的最低 API 不能低于 26：$apiLevel" }
        return RuntimeBundleTarget.Android(abi = abi, apiLevel = apiLevel)
    }

    private fun parseFormat(json: JSONObject): RuntimeBundleFormat.AndroidApk {
        json.requireOnlyKeys("android_apk")
        json.getJSONObject("android_apk").requireOnlyKeys()
        return RuntimeBundleFormat.AndroidApk
    }

    private fun parseRoots(
        json: JSONObject,
        target: RuntimeBundleTarget.Android,
    ): AndroidRuntimeRoots {
        json.requireOnlyKeys("native", "assets")
        val native = requireRelativePath(json.getString("native"), "native root")
        val assets = requireRelativePath(json.getString("assets"), "assets root")
        require(native == "jniLibs/${target.abi}") {
            "Android native root 必须与目标 ABI 一致：$native"
        }
        require(assets.startsWith("assets/") && assets.length > "assets/".length) {
            "Android assets root 必须位于 assets/ 下：$assets"
        }
        return AndroidRuntimeRoots(native = native, assets = assets)
    }

    private fun parseComponent(json: JSONObject): AndroidRuntimeComponent {
        json.requireOnlyKeys("name", "version", "source")
        val name = json.getString("name")
        require(name.matches(declaredNamePattern)) { "非法 runtime 组件名：$name" }
        val version = json.getString("version")
        require(version.isNotBlank()) { "runtime 组件 $name 的版本不能为空" }
        return AndroidRuntimeComponent(
            name = name,
            version = version,
            source = parseComponentSource(json.getJSONObject("source")),
        )
    }

    private fun parseComponentSource(json: JSONObject): AndroidRuntimeComponentSource {
        val keys = json.keyNames()
        require(keys.size == 1) { "runtime 组件来源必须且只能声明一种类型" }
        return when (val kind = keys.single()) {
            "archive" -> {
                val archive = json.getJSONObject(kind).requireOnlyKeys("sha256")
                AndroidRuntimeComponentSource.Archive(
                    identity = parseSourceIdentity(archive.getString("sha256")),
                )
            }
            "package" -> parsePackageSource(json.getJSONObject(kind))
            "artifact" -> {
                json.getJSONObject(kind).requireOnlyKeys()
                AndroidRuntimeComponentSource.Artifact
            }
            else -> error("未知 runtime 组件来源：$kind")
        }
    }

    private fun parseSourceIdentity(value: String): RuntimeSourceIdentity.Sha256 {
        require(value.matches(sourceSha256Pattern)) { "非法 runtime 来源 SHA-256：$value" }
        return RuntimeSourceIdentity.Sha256(value)
    }

    private fun parsePackageSource(json: JSONObject): AndroidRuntimeComponentSource.Package {
        json.requireOnlyKeys("options", "products", "target")
        val options = json.getJSONArray("options").mapStrings()
        val products = when (val declared = json.get("products")) {
            "whole-install" -> AndroidRuntimePackageProducts.WholeInstall
            is JSONArray -> AndroidRuntimePackageProducts.Selected(declared.mapStrings().also { names ->
                require(names.isNotEmpty() && names.distinct().size == names.size) {
                    "package products 必须是非空且不重复的名称列表"
                }
            })
            else -> error("非法 package products：$declared")
        }
        val target = json.getJSONObject("target").requireOnlyKeys("os", "arch")
        return AndroidRuntimeComponentSource.Package(
            options = options,
            products = products,
            target = AndroidRuntimePackageTarget(
                os = target.getString("os"),
                arch = target.getString("arch"),
            ),
        )
    }

    private fun parseNativeFile(json: JSONObject): AndroidRuntimeNativeFile {
        json.requireOnlyKeys("component", "path")
        return AndroidRuntimeNativeFile(
            component = json.getString("component"),
            path = requireNativeLibraryName(json.getString("path")),
        )
    }

    private fun parseAsset(json: JSONObject): AndroidRuntimeAsset {
        json.requireOnlyKeys("component", "path")
        return AndroidRuntimeAsset(
            component = json.getString("component"),
            path = requireRelativePath(json.getString("path"), "asset"),
        )
    }

    private fun parseRuntimeLink(json: JSONObject): AndroidRuntimeLink {
        json.requireOnlyKeys("component", "path", "target")
        val target = json.getJSONObject("target").requireOnlyKeys("native")
        return AndroidRuntimeLink(
            component = json.getString("component"),
            path = requireRelativePath(json.getString("path"), "runtime link"),
            target = AndroidRuntimeLinkTarget.Native(
                requireNativeLibraryName(target.getString("native")),
            ),
        )
    }

    private fun parseCommand(json: JSONObject): AndroidRuntimeCommand {
        json.requireOnlyKeys("component", "alias", "target", "arguments")
        val alias = json.getString("alias")
        require(alias.matches(declaredNamePattern)) { "非法 runtime 命令别名：$alias" }
        return AndroidRuntimeCommand(
            component = json.getString("component"),
            alias = alias,
            target = parseCommandTarget(json.getJSONObject("target")),
            arguments = json.getJSONArray("arguments").mapObjects(::parseCommandArgument),
        )
    }

    private fun parseCommandArgument(json: JSONObject): AndroidRuntimeCommandArgument {
        val keys = json.keyNames()
        require(keys.size == 1) { "runtime 命令参数必须且只能声明一种类型" }
        return when (val kind = keys.single()) {
            "literal" -> AndroidRuntimeCommandArgument.Literal(
                json.getString(kind).also { value ->
                    require('\u0000' !in value) { "runtime 命令字面参数不能包含 NUL" }
                },
            )
            "asset" -> AndroidRuntimeCommandArgument.Asset(
                requireRelativePath(json.getString(kind), "command argument asset"),
            )
            else -> error("未知 runtime 命令参数：$kind")
        }
    }

    private fun parseCommandTarget(json: JSONObject): AndroidRuntimeNativeCommandTarget {
        json.requireOnlyKeys("native")
        return AndroidRuntimeNativeCommandTarget(
            requireNativeLibraryName(json.getString("native")),
        )
    }

    private fun parseEnvironment(json: JSONObject): AndroidRuntimeEnvironment {
        json.requireOnlyKeys("fixed", "paths", "prepend_paths")
        val fixed = json.getJSONObject("fixed").mapEntries { name, value ->
            requireEnvironmentName(name)
            AndroidRuntimeFixedEnvironment(
                name,
                value as? String ?: error("环境变量 $name 必须是字符串"),
            )
        }
        val paths = json.getJSONObject("paths").mapEntries { name, value ->
            requireEnvironmentName(name)
            AndroidRuntimePathEnvironment(name, parseLocation(value as JSONObject))
        }
        val prependPaths = json.getJSONObject("prepend_paths").mapEntries { name, value ->
            requireEnvironmentName(name)
            val locations = (value as? JSONArray)?.mapObjects(::parseLocation)
                ?: error("环境变量 $name 必须是路径数组")
            require(locations.isNotEmpty()) { "路径环境变量 $name 不能为空" }
            AndroidRuntimePrependPathEnvironment(name, locations)
        }
        val names = fixed.map { it.name } + paths.map { it.name } + prependPaths.map { it.name }
        require(names.distinct().size == names.size) {
            "同一环境变量不能同时使用 fixed、paths 与 prepend_paths"
        }
        require(COMMAND_SPEC_DIRECTORY_ENV !in names) {
            "$COMMAND_SPEC_DIRECTORY_ENV 由 Android runtime 安装器保留"
        }
        return AndroidRuntimeEnvironment(fixed, paths, prependPaths)
    }

    private fun parseLocation(json: JSONObject): AndroidRuntimeLocation {
        val keys = json.keyNames()
        require(keys.size == 1) { "runtime 路径引用必须且只能声明一种类型" }
        return when (val kind = keys.single()) {
            "asset" -> AndroidRuntimeLocation.Asset(
                requireRelativePath(json.getString(kind), "environment asset"),
            )
            "native" -> {
                require(json.getBoolean(kind)) { "native 路径引用必须为 true" }
                AndroidRuntimeLocation.Native
            }
            "commands" -> {
                require(json.getBoolean(kind)) { "commands 路径引用必须为 true" }
                AndroidRuntimeLocation.Commands
            }
            else -> error("未知 runtime 路径引用：$kind")
        }
    }

    private fun validate(manifest: AndroidRuntimeBundleManifest) {
        val componentNames = manifest.components.map(AndroidRuntimeComponent::name)
        require(componentNames.isNotEmpty()) { "Android runtime bundle 不能没有组件" }
        require(componentNames.distinct().size == componentNames.size) {
            "Android runtime bundle 存在重复组件"
        }
        val knownComponents = componentNames.toSet()

        fun requireComponent(component: String, owner: String) {
            require(component in knownComponents) { "$owner 引用了未知组件：$component" }
        }

        manifest.nativeFiles.forEach { requireComponent(it.component, "native 文件") }
        manifest.assets.forEach { requireComponent(it.component, "asset") }
        manifest.runtimeLinks.forEach { requireComponent(it.component, "runtime link") }
        manifest.commands.forEach { requireComponent(it.component, "command") }

        val nativeByPath = manifest.nativeFiles.associateBy(AndroidRuntimeNativeFile::path)
        require(nativeByPath.size == manifest.nativeFiles.size) {
            "Android runtime bundle 存在重复 native 输出"
        }
        require(manifest.assets.map(AndroidRuntimeAsset::path).distinct().size == manifest.assets.size) {
            "Android runtime bundle 存在重复 asset 输出"
        }
        validateAssetOverlap(manifest.assets)

        fun requireDeclaredAsset(path: String, owner: String) {
            require(manifest.assets.any { asset ->
                path.isInside(asset.path) || asset.path.isInside(path)
            }) {
                "$owner 指向未声明的 asset：$path"
            }
        }

        require(manifest.runtimeLinks.map(AndroidRuntimeLink::path).distinct().size == manifest.runtimeLinks.size) {
            "Android runtime bundle 存在重复 runtime link"
        }
        manifest.runtimeLinks.forEach { link ->
            val native = nativeByPath[link.target.path]
                ?: error("runtime link 指向未声明的 native 文件：${link.target.path}")
            require(native.component == link.component) {
                "runtime link 与 native 文件不属于同一组件：${link.path}"
            }
            require(manifest.assets.any { asset ->
                asset.component == link.component && link.path.startsWith("${asset.path}/")
            }) { "runtime link 不在组件声明的 asset tree 内部：${link.path}" }
        }
        validatePathOverlap(manifest.runtimeLinks.map(AndroidRuntimeLink::path), "runtime link")

        require(manifest.commands.map(AndroidRuntimeCommand::alias).distinct().size == manifest.commands.size) {
            "Android runtime bundle 存在重复命令别名"
        }
        manifest.commands.forEach { command ->
            val native = nativeByPath[command.target.path]
                ?: error("命令 ${command.alias} 指向未声明的 native 文件：${command.target.path}")
            require(native.component == command.component) {
                "命令 ${command.alias} 与 native 文件不属于同一组件"
            }
            command.arguments.forEach { argument ->
                when (argument) {
                    is AndroidRuntimeCommandArgument.Literal -> Unit
                    is AndroidRuntimeCommandArgument.Asset -> {
                        require(manifest.assets.any { asset ->
                            asset.component == command.component && argument.path.isInside(asset.path)
                        }) {
                            "命令 ${command.alias} 的固定参数指向未声明的 asset：${argument.path}"
                        }
                    }
                }
            }
        }
        manifest.environment.paths.forEach { variable ->
            val location = variable.location
            if (location is AndroidRuntimeLocation.Asset) {
                requireDeclaredAsset(location.path, "环境变量 ${variable.name}")
            }
        }
        manifest.environment.prependPaths.forEach { variable ->
            require(variable.locations.distinct().size == variable.locations.size) {
                "路径环境变量 ${variable.name} 包含重复贡献"
            }
            variable.locations.forEach { location ->
                if (location is AndroidRuntimeLocation.Asset) {
                    requireDeclaredAsset(location.path, "环境变量 ${variable.name}")
                }
            }
        }
    }

    private fun validateAssetOverlap(assets: List<AndroidRuntimeAsset>) {
        validatePathOverlap(assets.map(AndroidRuntimeAsset::path), "asset 输出")
    }

    private fun validatePathOverlap(paths: List<String>, owner: String) {
        paths.forEachIndexed { index, current ->
            paths.drop(index + 1).forEach { other ->
                require(!current.isInside(other) && !other.isInside(current)) {
                    "Android runtime $owner 重叠：$current 与 $other"
                }
            }
        }
    }

    private fun String.isInside(root: String): Boolean = this == root || startsWith("$root/")

    private fun requireEnvironmentName(name: String) {
        require(name.matches(environmentNamePattern)) { "非法环境变量名：$name" }
    }

    private fun requireRelativePath(value: String, owner: String): String {
        require(value.isNotBlank() && !value.startsWith('/')) { "$owner 必须是相对路径：$value" }
        val parts = value.split('/')
        require(parts.none { it.isEmpty() || it == "." || it == ".." }) {
            "$owner 包含非法路径片段：$value"
        }
        return value
    }

    private fun requireNativeLibraryName(value: String): String {
        require(value.startsWith("lib") && value.endsWith(".so") && '/' !in value) {
            "非法 Android native 文件名：$value"
        }
        return value
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte) }

    private fun JSONObject.requireOnlyKeys(vararg allowed: String): JSONObject {
        val actual = keyNames()
        val expected = allowed.toSet()
        require(actual == expected) {
            "JSON 字段不匹配，期望 ${expected.sorted()}，实际 ${actual.sorted()}"
        }
        return this
    }

    private fun <T> JSONObject.mapEntries(transform: (String, Any) -> T): List<T> =
        keyNames().sorted().map { key -> transform(key, get(key)) }

    private fun JSONObject.keyNames(): Set<String> = keys().asSequence().toSet()

    private fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
        List(length()) { index -> transform(getJSONObject(index)) }

    private fun JSONArray.mapStrings(): List<String> =
        List(length()) { index -> getString(index) }
}
