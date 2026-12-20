package com.ririv.infinity.prefixruntime

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Paths
import java.security.DigestInputStream
import java.security.MessageDigest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarConstants

data class InstalledPrefixRuntime(
    val identity: String,
    val root: File,
    val prefix: File,
    val manifest: PrefixRuntimeManifest,
)

object PrefixRuntimeInstaller {
    private const val MANIFEST_NAME = "prefix-runtime.json"
    private const val MAX_MANIFEST_BYTES = 1024 * 1024

    fun install(
        archive: InputStream,
        expectedSha256: String,
        installRoot: File,
        processAdapterExecutable: File,
    ): InstalledPrefixRuntime {
        require(processAdapterExecutable.isFile && processAdapterExecutable.canExecute()) {
            "Provider exec-server 不存在或不可执行：$processAdapterExecutable"
        }
        val destination = installArchive(archive, expectedSha256, installRoot) { prefix, manifest ->
            installProcessAdapter(prefix.resolve(manifest.processAdapter.executable), processAdapterExecutable)
        }
        return loadInstalled(expectedSha256, destination, processAdapterExecutable)
    }

    /** Installs a separate package and returns its Prefix without an exec-server. */
    fun installComponent(
        archive: InputStream,
        expectedSha256: String,
        installRoot: File,
        requiredExecutable: String,
    ): File {
        val executablePath = requiredExecutable.requireArchivePath()
        val destination = installArchive(archive, expectedSha256, installRoot) { prefix, manifest ->
            require(manifest.prefixRoot == "prefix") { "独立组件根目录必须为 prefix" }
            requireExecutable(prefix, executablePath)
        }
        val prefix = destination.resolve("prefix")
        requireExecutable(prefix, executablePath)
        return prefix
    }

    private fun installArchive(
        archive: InputStream,
        expectedSha256: String,
        installRoot: File,
        prepare: (File, PrefixRuntimeManifest) -> Unit,
    ): File {
        require(expectedSha256.matches(Regex("[0-9a-f]{64}"))) { "Prefix Runtime SHA-256 非法" }
        check(installRoot.mkdirs() || installRoot.isDirectory) { "无法创建安装目录：$installRoot" }
        val destination = File(installRoot, expectedSha256)
        val staging = Files.createTempDirectory(installRoot.toPath(), ".install-").toFile()
        try {
            val archiveFile = staging.resolve("payload.tar")
            val actualSha256 = copyAndHash(archive, archiveFile)
            require(actualSha256 == expectedSha256) {
                "Prefix Runtime 内容身份不匹配：期望=$expectedSha256，实际=$actualSha256"
            }
            if (destination.isDirectory) return destination

            val content = staging.resolve("content").also { check(it.mkdir()) }
            val manifestBytes = extract(archiveFile, content)
            val manifest = PrefixRuntimeManifest.parse(manifestBytes.decodeToString())
            require(manifest.targetOs == "android" && manifest.targetArch == "aarch64") {
                "Prefix Runtime 目标平台不匹配：${manifest.targetOs}/${manifest.targetArch}"
            }
            val prefix = content.resolve(manifest.prefixRoot)
            require(prefix.isDirectory) { "Prefix Runtime 缺少 prefix 根目录：${manifest.prefixRoot}" }
            val adapter = prefix.resolve(manifest.processAdapter.executable).toPath()
            require(!Files.exists(adapter, NOFOLLOW_LINKS)) {
                "Prefix Runtime archive 不得自行提供 exec-server"
            }
            prepare(prefix, manifest)
            check(content.renameTo(destination) || destination.isDirectory) {
                "无法原子安装 Prefix Runtime：$destination"
            }
            return destination
        } finally {
            Files.walk(staging.toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
            }
        }
    }

    private fun copyAndHash(archive: InputStream, destination: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val source = DigestInputStream(archive, digest)
        source.use { input ->
            destination.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readManifest(root: File): PrefixRuntimeManifest =
        PrefixRuntimeManifest.parse(root.resolve(MANIFEST_NAME).readText())

    private fun requireExecutable(prefix: File, path: String) {
        val executable = prefix.safeResolve(path)
        require(executable.isFile && executable.canExecute()) {
            "Prefix 组件缺少可执行文件：$path"
        }
    }

    private fun loadInstalled(
        identity: String,
        root: File,
        processAdapterExecutable: File,
    ): InstalledPrefixRuntime {
        val manifest = readManifest(root)
        val prefix = root.resolve(manifest.prefixRoot)
        require(prefix.isDirectory) { "已安装 Prefix Runtime 缺少 prefix 根目录" }
        val adapter = prefix.resolve(manifest.processAdapter.executable)
        if (!Files.isSymbolicLink(adapter.toPath()) ||
            Files.readSymbolicLink(adapter.toPath()) != processAdapterExecutable.toPath()
        ) {
            if (Files.isSymbolicLink(adapter.toPath())) Files.delete(adapter.toPath())
            require(!adapter.exists()) { "已安装 Prefix Runtime 的 exec-server 不是 Provider 链接" }
            installProcessAdapter(adapter, processAdapterExecutable)
        }
        require(adapter.isFile && adapter.canExecute()) { "已安装 Prefix Runtime 缺少 exec-server" }
        return InstalledPrefixRuntime(identity, root, prefix, manifest)
    }

    private fun installProcessAdapter(adapter: File, executable: File) {
        adapter.parentFile?.mkdirs()
        Files.createSymbolicLink(adapter.toPath(), executable.toPath())
    }

    private fun extract(archive: File, staging: File): ByteArray {
        var manifest: ByteArray? = null
        val extractionRoot = staging.canonicalFile
        val seen = mutableSetOf<String>()
        TarArchiveInputStream(archive.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                require(!entry.isSparse) { "Prefix Runtime 不支持 sparse tar：${entry.name}" }
                val regularFile = entry.linkFlag == TarConstants.LF_NORMAL || entry.linkFlag == TarConstants.LF_OLDNORM
                val relative = entry.name.removeSuffix("/").requireArchivePath()
                require(seen.add(relative)) { "Prefix Runtime 条目重复：$relative" }
                require(
                    (relative == MANIFEST_NAME && regularFile) ||
                        relative.startsWith("prefix/") ||
                        (relative == "prefix" && entry.isDirectory),
                ) {
                    "Prefix Runtime 包含未知根条目：$relative"
                }
                val destination = extractionRoot.resolve(relative)
                destination.requireSafeParents(extractionRoot)
                require(!Files.isSymbolicLink(destination.toPath())) {
                    "Prefix Runtime 条目不能覆盖 symlink：$relative"
                }
                when {
                    entry.isDirectory -> {
                        check(destination.mkdirs() || destination.isDirectory)
                    }
                    regularFile -> {
                        require(!destination.exists()) { "Prefix Runtime 条目重复：$relative" }
                        destination.parentFile?.mkdirs()
                        if (relative == MANIFEST_NAME) {
                            require(entry.size in 1..MAX_MANIFEST_BYTES) { "Prefix Runtime manifest 大小非法" }
                            val bytes = ByteArray(entry.size.toInt())
                            DataInputStream(input).readFully(bytes)
                            destination.writeBytes(bytes)
                            manifest = bytes
                        } else {
                            destination.outputStream().buffered().use { output -> input.copyTo(output) }
                            if (entry.mode and EXECUTABLE_MASK != 0) {
                                check(destination.setExecutable(true, false)) {
                                    "无法设置 Prefix Runtime 可执行权限：$relative"
                                }
                            }
                        }
                    }
                    entry.isSymbolicLink -> extractSymlink(entry, destination, extractionRoot)
                    else -> error("Prefix Runtime 包含不支持的 tar 条目：$relative")
                }
            }
        }
        seen.forEach { relative ->
            val path = extractionRoot.resolve(relative)
            if (Files.isSymbolicLink(path.toPath())) {
                require(path.canonicalFile.toPath().startsWith(extractionRoot.resolve("prefix").toPath()) &&
                    Files.exists(path.toPath())
                ) {
                    "Prefix Runtime symlink 无法解析到 prefix 内部：$relative"
                }
            }
        }
        return requireNotNull(manifest) { "Prefix Runtime 缺少 $MANIFEST_NAME" }
    }

    private fun extractSymlink(entry: TarArchiveEntry, destination: File, staging: File) {
        require(!destination.exists() && !Files.isSymbolicLink(destination.toPath())) {
            "Prefix Runtime 条目重复：${entry.name}"
        }
        val target = entry.linkName.requireArchivePath(allowParent = true)
        require(!target.startsWith('/')) { "Prefix Runtime symlink 必须使用相对路径" }
        val parent = requireNotNull(destination.parentFile)
        val resolved = parent.toPath().resolve(target).normalize()
        val prefixRoot = staging.resolve("prefix").toPath().normalize()
        require(resolved.startsWith(prefixRoot) && resolved != prefixRoot) {
            "Prefix Runtime symlink 越出 prefix：${entry.name} -> $target"
        }
        parent.mkdirs()
        Files.createSymbolicLink(destination.toPath(), Paths.get(target))
    }

    private fun File.requireSafeParents(root: File) {
        var current = parentFile
        while (current != null && current != root) {
            require(!Files.isSymbolicLink(current.toPath())) { "Prefix Runtime 条目父目录是 symlink：$this" }
            current = current.parentFile
        }
        require(current == root) { "Prefix Runtime 条目越出安装目录：$this" }
    }

    private fun File.safeResolve(relative: String): File {
        val destination = resolve(relative).canonicalFile
        require(destination.toPath().startsWith(canonicalFile.toPath())) {
            "Prefix Runtime 条目越出安装目录：$relative"
        }
        return destination
    }

    private fun String.requireArchivePath(allowParent: Boolean = false): String = also {
        require(isNotEmpty() && !startsWith('/') && '\\' !in this) { "非法 tar 路径：$this" }
        val parts = split('/')
        require(parts.none(String::isEmpty)) { "非法 tar 路径：$this" }
        if (!allowParent) require(parts.none { it == ".." || it == "." }) { "非法 tar 路径：$this" }
    }

    private const val EXECUTABLE_MASK = 0b001_001_001
}
