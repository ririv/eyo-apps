package com.ririv.infinity.nativecli.runtime

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream

/**
 * tar 提取器需要保留执行位和符号链接。
 *
 * runtime 资产里常见的：
 *
 * - `bin/` 下的可执行文件权限
 * - `lib*.so` 及其符号链接链
 *
 * 都不能在提取阶段丢失，因此这里不能退化成 zip 风格的普通文件复制。
 */
class TarArchiveProcessor : ArchiveProcessor {
    override fun extract(inputStream: InputStream, targetDir: File) {
        TarArchiveInputStream(inputStream.buffered()).use { tar ->
            extractTarEntries(tar, targetDir)
        }
    }
}

/**
 * `tar.zst` 是 Android runtime 资产仓库的正式 payload 格式候选。
 *
 * 当前先把提取能力放到通用 runtime 层，避免后续在具体业务模块里散落格式判断。
 */
class TarZstdArchiveProcessor : ArchiveProcessor {
    override fun extract(inputStream: InputStream, targetDir: File) {
        ZstdCompressorInputStream(inputStream.buffered()).use { compressed ->
            TarArchiveInputStream(compressed).use { tar ->
                extractTarEntries(tar, targetDir)
            }
        }
    }
}

private fun extractTarEntries(
    tar: TarArchiveInputStream,
    targetDir: File,
) {
    var entry = tar.nextEntry
    while (entry != null) {
        extractTarEntry(tar, entry, targetDir)
        entry = tar.nextEntry
    }
}

private fun extractTarEntry(
    tar: TarArchiveInputStream,
    entry: TarArchiveEntry,
    targetDir: File,
) {
    val outputPath = resolveTarEntryPath(targetDir.toPath(), entry.name)
    when {
        entry.isDirectory -> {
            Files.createDirectories(outputPath)
            applyTarMode(outputPath.toFile(), entry.mode, isDirectory = true)
        }

        entry.isSymbolicLink -> {
            Files.createDirectories(outputPath.parent)
            val linkTarget = outputPath.parent.resolve(entry.linkName).normalize()
            require(linkTarget.startsWith(targetDir.toPath())) {
                "归档符号链接越出目标目录：${entry.name} -> ${entry.linkName}"
            }
            Files.deleteIfExists(outputPath)
            Files.createSymbolicLink(outputPath, outputPath.fileSystem.getPath(entry.linkName))
        }

        entry.isLink -> {
            val linkTarget = resolveTarEntryPath(targetDir.toPath(), entry.linkName)
            require(Files.isRegularFile(linkTarget)) {
                "归档硬链接目标不存在：${entry.name} -> ${entry.linkName}"
            }
            Files.createDirectories(outputPath.parent)
            Files.deleteIfExists(outputPath)
            Files.createLink(outputPath, linkTarget)
        }

        entry.isFile -> {
            Files.createDirectories(outputPath.parent)
            FileOutputStream(outputPath.toFile()).use { output ->
                tar.copyTo(output)
            }
            applyTarMode(outputPath.toFile(), entry.mode, isDirectory = false)
        }

        else -> error("不支持的 tar 条目类型：${entry.name}")
    }
}

private fun resolveTarEntryPath(targetRoot: Path, entryName: String): Path {
    val normalized = targetRoot.resolve(entryName).normalize()
    if (!normalized.startsWith(targetRoot)) {
        throw IllegalArgumentException("非法的归档路径：$entryName")
    }
    return normalized
}

private fun applyTarMode(
    file: File,
    mode: Int,
    isDirectory: Boolean,
) {
    val ownerReadable = mode and 0b100_000_000 != 0
    val ownerWritable = mode and 0b010_000_000 != 0
    val anyExecutable = mode and 0b001_001_001 != 0

    check(file.setReadable(ownerReadable, true)) { "无法设置 tar 条目读权限：${file.path}" }
    check(file.setWritable(ownerWritable, true)) { "无法设置 tar 条目写权限：${file.path}" }
    check(file.setExecutable(isDirectory || anyExecutable, true)) {
        "无法设置 tar 条目执行权限：${file.path}"
    }
}
