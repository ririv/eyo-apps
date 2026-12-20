package com.ririv.infinity.nativecli.runtime

import android.content.Context
import android.os.Build
import com.ririv.infinity.nativecli.CliEnvContribution
import com.ririv.infinity.nativecli.CliEnvPlan
import com.ririv.infinity.nativecli.NativeCliDeployer
import com.ririv.infinity.nativecli.NativeCliPlugin
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipFile

object AndroidRuntimeBundlePlugin : NativeCliPlugin {
    override fun prepare(context: Context): CliEnvPlan =
        AndroidRuntimeBundleInstaller.install(context).environment
}

data class AndroidRuntimeBundleInstallation(
    val manifest: AndroidRuntimeBundleManifest,
    val root: File,
    val assetRoot: File,
    val commandsRoot: File,
    val nativeRoot: File,
    val environment: CliEnvPlan,
) {
    fun requireCommand(alias: String): File = File(commandsRoot, alias).also { command ->
        check(command.exists()) { "Android runtime bundle 不包含命令：$alias" }
    }

    fun requireAsset(path: String): File = containedFile(assetRoot, path).also { asset ->
        check(asset.exists()) { "Android runtime bundle 不包含 asset：$path" }
    }
}

object AndroidRuntimeBundleInstaller {
    private const val READY_MARKER = ".ready"
    private const val COMMAND_SPECS_DIRECTORY = ".specs"
    private const val COMMAND_DISPATCHER_LIBRARY = "libruntime_command_exec.so"
    private val lock = ReentrantLock()

    fun install(context: Context): AndroidRuntimeBundleInstallation {
        val appContext = context.applicationContext
        val loaded = AndroidRuntimeBundleManifestLoader.load(appContext)
        validateDevice(loaded.manifest.target)
        validateNativeFiles(loaded.manifest, appContext.applicationInfo.nativeLibraryDir)
        val nativeRoot = File(appContext.applicationInfo.nativeLibraryDir)
        val bundlesRoot = File(appContext.filesDir, "runtime-bundles").apply { mkdirs() }
        val installationSha256 = loaded.installationIdentity.value
        val root = File(bundlesRoot, installationSha256)

        lock.lock()
        try {
            if (!isInstallationComplete(root, installationSha256, loaded.manifest, nativeRoot)) {
                installBundle(appContext, loaded, nativeRoot, root)
            }
        } finally {
            lock.unlock()
        }

        return createInstallation(loaded.manifest, installationSha256, root, nativeRoot)
    }

    private fun validateNativeFiles(manifest: AndroidRuntimeBundleManifest, nativeLibraryDir: String) {
        val nativeRoot = File(nativeLibraryDir)
        manifest.nativeFiles.forEach { native ->
            check(File(nativeRoot, native.path).isFile) {
                "缺少 Android runtime native 文件：${native.path}"
            }
        }
    }

    private fun validateDevice(target: RuntimeBundleTarget.Android) {
        check(target.abi in Build.SUPPORTED_ABIS) {
            "设备 ABI ${Build.SUPPORTED_ABIS.joinToString()} 与 runtime bundle ${target.abi} 不匹配"
        }
        check(Build.VERSION.SDK_INT >= target.apiLevel) {
            "设备 API ${Build.VERSION.SDK_INT} 低于 runtime bundle 要求的 ${target.apiLevel}"
        }
    }

    private fun installBundle(
        context: Context,
        loaded: LoadedAndroidRuntimeBundle,
        nativeRoot: File,
        finalRoot: File,
    ) {
        val tempRoot = File(finalRoot.parentFile, "${finalRoot.name}.tmp")
        if (tempRoot.exists()) tempRoot.deleteRecursively()
        check(tempRoot.mkdirs()) { "无法创建 Android runtime 临时目录：${tempRoot.absolutePath}" }

        try {
            val assetRoot = File(tempRoot, "assets").apply { mkdirs() }
            val commandsRoot = File(tempRoot, "commands").apply { mkdirs() }
            copyRuntimeAssets(context, loaded.manifest, assetRoot)
            installRuntimeLinks(loaded.manifest, assetRoot, nativeRoot)
            installCommands(
                manifest = loaded.manifest,
                stagedAssetRoot = assetRoot,
                installedAssetRoot = File(finalRoot, "assets"),
                commandsRoot = commandsRoot,
                nativeRoot = nativeRoot,
            )
            File(tempRoot, READY_MARKER).writeText(loaded.installationIdentity.value)

            if (finalRoot.exists()) finalRoot.deleteRecursively()
            check(tempRoot.renameTo(finalRoot)) {
                "无法切换 Android runtime 目录：${tempRoot.absolutePath} -> ${finalRoot.absolutePath}"
            }
        } catch (error: Throwable) {
            if (tempRoot.exists()) tempRoot.deleteRecursively()
            throw error
        }
    }

    private fun copyRuntimeAssets(
        context: Context,
        manifest: AndroidRuntimeBundleManifest,
        assetRoot: File,
    ) {
        val packagedRoot = manifest.roots.assets.removePrefix("assets/")
        check(
            AndroidRuntimeBundleManifestLoader.MANIFEST_ASSET_PATH ==
                "$packagedRoot/runtime-bundle.json",
        ) {
            "runtime manifest 与 assets root 不一致：${manifest.roots.assets}"
        }
        val declaredRoots = manifest.assets.map { asset ->
            val target = containedFile(assetRoot, asset.path)
            check(target.mkdirs() || target.isDirectory) {
                "无法创建 Android runtime asset 根目录：${target.absolutePath}"
            }
            asset.path
        }
        val copiedRoots = mutableSetOf<String>()
        val packageFile = File(context.applicationInfo.sourceDir)
        check(packageFile.isFile) { "找不到 Android APK：${packageFile.absolutePath}" }

        ZipFile(packageFile).use { apk ->
            val entries = apk.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val prefix = "assets/$packagedRoot/"
                if (!entry.name.startsWith(prefix)) continue
                val relativePath = entry.name.removePrefix(prefix).removeSuffix("/")
                val declaredRoot = declaredRoots.firstOrNull { root ->
                    relativePath == root || relativePath.startsWith("$root/")
                } ?: continue
                copiedRoots += declaredRoot
                val target = containedFile(assetRoot, relativePath)
                if (entry.isDirectory) {
                    check(target.mkdirs() || target.isDirectory) {
                        "无法创建 Android runtime asset 目录：${target.absolutePath}"
                    }
                    continue
                }
                target.parentFile?.let { parent ->
                    check(parent.mkdirs() || parent.isDirectory) {
                        "无法创建 Android runtime asset 父目录：${parent.absolutePath}"
                    }
                }
                apk.getInputStream(entry).use { input ->
                    FileOutputStream(target).use(input::copyTo)
                }
            }
        }
        val missingRoots = declaredRoots - copiedRoots
        check(missingRoots.isEmpty()) {
            "APK 缺少声明的 Android runtime asset tree：${missingRoots.joinToString()}"
        }
    }

    private fun installRuntimeLinks(
        manifest: AndroidRuntimeBundleManifest,
        assetRoot: File,
        nativeRoot: File,
    ) {
        manifest.runtimeLinks.forEach { link ->
            val target = File(nativeRoot, link.target.path)
            check(target.isFile) { "缺少 Android runtime native 文件：${target.absolutePath}" }
            val destination = containedFile(assetRoot, link.path)
            destination.parentFile?.let { parent ->
                check(parent.mkdirs() || parent.isDirectory) {
                    "无法创建 runtime link 父目录：${parent.absolutePath}"
                }
            }
            check(!destination.exists()) {
                "runtime link 与已交付 asset 冲突：${destination.absolutePath}"
            }
            check(NativeCliDeployer.ensureSymlink(target, destination)) {
                "无法安装 Android runtime link：${destination.absolutePath}"
            }
        }
    }

    private fun installCommands(
        manifest: AndroidRuntimeBundleManifest,
        stagedAssetRoot: File,
        installedAssetRoot: File,
        commandsRoot: File,
        nativeRoot: File,
    ) {
        val specsRoot = File(commandsRoot, COMMAND_SPECS_DIRECTORY)
        manifest.commands.forEach { command ->
            val target = File(nativeRoot, command.target.path).also { file ->
                check(file.isFile) { "缺少 Android runtime 命令文件：${file.absolutePath}" }
            }
            val commandFile = File(commandsRoot, command.alias)
            if (command.arguments.isEmpty()) {
                check(NativeCliDeployer.ensureSymlink(target, commandFile)) {
                    "无法安装 Android runtime 命令：${command.alias}"
                }
            } else {
                val fixedArguments = resolveAndroidRuntimeCommandArguments(
                    command = command,
                    stagedAssetRoot = stagedAssetRoot,
                    installedAssetRoot = installedAssetRoot,
                )
                check(specsRoot.mkdirs() || specsRoot.isDirectory) {
                    "无法创建 runtime command spec 目录：${specsRoot.absolutePath}"
                }
                File(specsRoot, command.alias).writeBytes(
                    AndroidRuntimeCommandSpec.encode(target.absolutePath, fixedArguments),
                )
                val dispatcher = File(nativeRoot, COMMAND_DISPATCHER_LIBRARY)
                check(dispatcher.isFile) {
                    "缺少 Android runtime command dispatcher：${dispatcher.absolutePath}"
                }
                check(NativeCliDeployer.ensureSymlink(dispatcher, commandFile)) {
                    "无法安装带固定参数的 Android runtime 命令：${command.alias}"
                }
            }
        }
    }

    internal fun resolveAndroidRuntimeCommandArguments(
        command: AndroidRuntimeCommand,
        stagedAssetRoot: File,
        installedAssetRoot: File,
    ): List<String> = command.arguments.map { argument ->
        when (argument) {
            is AndroidRuntimeCommandArgument.Literal -> argument.value
            is AndroidRuntimeCommandArgument.Asset -> {
                val stagedAsset = containedFile(stagedAssetRoot, argument.path)
                check(stagedAsset.exists()) {
                    "缺少命令 ${command.alias} 的固定参数 asset：${stagedAsset.absolutePath}"
                }
                containedFile(installedAssetRoot, argument.path).absolutePath
            }
        }
    }

    private fun createInstallation(
        manifest: AndroidRuntimeBundleManifest,
        installationSha256: String,
        root: File,
        nativeRoot: File,
    ): AndroidRuntimeBundleInstallation {
        check(isInstallationComplete(root, installationSha256, manifest, nativeRoot)) {
            "Android runtime bundle 未完成安装：${root.absolutePath}"
        }
        val assetRoot = File(root, "assets")
        val commandsRoot = File(root, "commands")
        val contributions = buildList {
            add(
                CliEnvContribution.Set(
                    AndroidRuntimeBundleManifestLoader.COMMAND_SPEC_DIRECTORY_ENV,
                    File(commandsRoot, COMMAND_SPECS_DIRECTORY).absolutePath,
                ),
            )
            manifest.environment.fixed.forEach { variable ->
                add(CliEnvContribution.Set(variable.name, variable.value))
            }
            manifest.environment.paths.forEach { variable ->
                add(
                    CliEnvContribution.Set(
                        variable.name,
                        resolveLocation(variable.location, assetRoot, nativeRoot, commandsRoot),
                    ),
                )
            }
            manifest.environment.prependPaths.forEach { variable ->
                add(
                    CliEnvContribution.PrependPath(
                        variable.name,
                        variable.locations.map { location ->
                            resolveLocation(location, assetRoot, nativeRoot, commandsRoot)
                        },
                    ),
                )
            }
        }
        return AndroidRuntimeBundleInstallation(
            manifest = manifest,
            root = root,
            assetRoot = assetRoot,
            commandsRoot = commandsRoot,
            nativeRoot = nativeRoot,
            environment = CliEnvPlan(
                owner = "android-runtime-bundle",
                contributions = contributions,
            ),
        )
    }

    private fun resolveLocation(
        location: AndroidRuntimeLocation,
        assetRoot: File,
        nativeRoot: File,
        commandsRoot: File,
    ): String = when (location) {
        is AndroidRuntimeLocation.Asset -> containedFile(assetRoot, location.path).absolutePath
        AndroidRuntimeLocation.Native -> nativeRoot.absolutePath
        AndroidRuntimeLocation.Commands -> commandsRoot.absolutePath
    }

    private fun isInstallationComplete(
        root: File,
        installationSha256: String,
        manifest: AndroidRuntimeBundleManifest,
        nativeRoot: File,
    ): Boolean = runCatching {
        if (File(root, READY_MARKER).readText() != installationSha256) return@runCatching false
        val assetRoot = File(root, "assets")
        val commandsRoot = File(root, "commands")
        if (manifest.assets.any { asset -> !containedFile(assetRoot, asset.path).exists() }) {
            return@runCatching false
        }
        if (manifest.runtimeLinks.any { link -> !containedFile(assetRoot, link.path).exists() }) {
            return@runCatching false
        }
        manifest.commands.all { command ->
            val commandFile = File(commandsRoot, command.alias)
            val target = File(nativeRoot, command.target.path)
            val expectedExecutable = if (command.arguments.isEmpty()) {
                target
            } else {
                File(nativeRoot, COMMAND_DISPATCHER_LIBRARY)
            }
            if (!commandFile.exists() || commandFile.canonicalFile != expectedExecutable.canonicalFile) {
                return@all false
            }
            if (command.arguments.isEmpty()) return@all true

            val spec = File(File(commandsRoot, COMMAND_SPECS_DIRECTORY), command.alias)
            if (!spec.isFile) return@all false
            val expectedSpec = AndroidRuntimeCommandSpec.encode(
                target = target.absolutePath,
                fixedArguments = resolveAndroidRuntimeCommandArguments(
                    command = command,
                    stagedAssetRoot = assetRoot,
                    installedAssetRoot = assetRoot,
                ),
            )
            spec.readBytes().contentEquals(expectedSpec)
        }
    }.getOrDefault(false)

}

internal object AndroidRuntimeCommandSpec {
    fun encode(target: String, fixedArguments: List<String>): ByteArray {
        require(target.isNotEmpty() && '\u0000' !in target) { "runtime 命令目标非法" }
        fixedArguments.forEach { argument ->
            require('\u0000' !in argument) { "runtime 固定参数不能包含 NUL" }
        }
        return ByteArrayOutputStream().use { output ->
            (listOf(target) + fixedArguments).forEach { argument ->
                output.write(argument.toByteArray(Charsets.UTF_8))
                output.write(0)
            }
            output.toByteArray()
        }
    }
}

internal fun containedFile(root: File, relativePath: String): File {
    val canonicalRoot = root.canonicalFile
    val unresolved = File(canonicalRoot, relativePath)
    val canonicalParent = requireNotNull(unresolved.parentFile).canonicalFile
    check(canonicalParent.toPath().startsWith(canonicalRoot.toPath())) {
        "Android runtime 路径越出根目录：$relativePath"
    }
    return File(canonicalParent, unresolved.name)
}
