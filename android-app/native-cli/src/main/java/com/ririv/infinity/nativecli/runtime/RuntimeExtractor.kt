package com.ririv.infinity.nativecli.runtime

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

interface ArchiveProcessor {
    fun extract(inputStream: InputStream, targetDir: File)
}

class ZipArchiveProcessor : ArchiveProcessor {
    override fun extract(inputStream: InputStream, targetDir: File) {
        val canonicalTarget = targetDir.canonicalFile
        ZipInputStream(inputStream).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                val outputFile = File(targetDir, entry.name).canonicalFile
                check(outputFile.toPath().startsWith(canonicalTarget.toPath())) {
                    "ZIP 条目越出目标目录：${entry.name}"
                }
                if (entry.isDirectory) {
                    outputFile.mkdirs()
                } else {
                    outputFile.parentFile?.mkdirs()
                    FileOutputStream(outputFile).use { fos ->
                        zis.copyTo(fos)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}

sealed interface RuntimeFingerprint {
    data class Sha256(val value: String) : RuntimeFingerprint
    data class AssetValue(val assetPath: String) : RuntimeFingerprint
}

/**
 * 运行时提取器。
 *
 * 当前实现具备这些特性：
 * 1. 内容寻址目录：不同指纹写入不同目录，不替换仍可用的旧运行时。
 * 2. 细粒度并发锁：按 runtimeId + version + abi + 指纹串行化提取。
 * 3. 临时目录提取：先解压到同一文件系统的 .tmp 目录，成功后再切换到正式目录。
 * 4. 成功标记：只有写出成功标记后，正式目录才会被视为可用。
 *
 * 正式目录只接受同文件系统重命名，不在失败后隐式退化为复制。
 */
class RuntimeExtractor(
    private val context: Context,
    private val runtimeId: String,
    private val version: String,
    private val assetPath: String,
    private val abi: String,
    private val fingerprint: RuntimeFingerprint,
    private val processor: ArchiveProcessor = ZipArchiveProcessor(),
) {
    companion object {
        private const val TAG = "RuntimeExtractor"
        private const val SUCCESS_MARKER = ".extracted_success"
        private val locks = mutableMapOf<String, ReentrantLock>()
        private fun getLock(key: String) = synchronized(locks) {
            locks.getOrPut(key) { ReentrantLock() }
        }
    }

    fun getRuntimeDir(): File = getRuntimeDir(resolveFingerprint())

    fun extractIfNeeded(): File {
        val currentFingerprint = resolveFingerprint()
        val targetDir = getRuntimeDir(currentFingerprint)
        val markerFile = File(targetDir, SUCCESS_MARKER)

        // 1. 无锁快速检查
        if (markerFile.exists()) {
            val storedFingerprint = markerFile.readText().trim()
            if (storedFingerprint == currentFingerprint.markerValue) {
                return targetDir
            }
            Log.i(
                TAG,
                "Fingerprint mismatch. Stored: $storedFingerprint, " +
                    "Current: ${currentFingerprint.markerValue}. Triggering re-extraction.",
            )
        }

        // 2. 精细化锁：仅锁定特定的运行时版本、架构与内容身份
        val lockKey = "$runtimeId:$version:$abi:${currentFingerprint.directoryName}"
        val lock = getLock(lockKey)

        lock.lock()
        try {
            // 3. 有锁二次检查
            if (markerFile.exists()) {
                val storedFingerprint = markerFile.readText().trim()
                if (storedFingerprint == currentFingerprint.markerValue) {
                    return targetDir
                }
            }

            Log.i(TAG, "Starting extraction for $lockKey")

            // 4. 准备临时解压目录 (在正式目录同级)
            val tempDir = File(targetDir.parentFile, "${targetDir.name}.tmp")
            if (tempDir.exists()) tempDir.deleteRecursively()
            check(tempDir.mkdirs()) { "无法创建运行时临时目录：${tempDir.absolutePath}" }

            if (fingerprint is RuntimeFingerprint.Sha256) {
                val digest = MessageDigest.getInstance("SHA-256")
                context.assets.open(assetPath).use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
                check(actual == fingerprint.value) {
                    "运行时资产 SHA-256 不匹配：$assetPath，期望 ${fingerprint.value}，实际 $actual"
                }
            }
            context.assets.open(assetPath).use { input ->
                processor.extract(input, tempDir)
            }

            // 6. 在临时目录写入最新的指纹
            File(tempDir, SUCCESS_MARKER).writeText(currentFingerprint.markerValue)

            // 7. 切换到内容寻址的正式目录，不删除其他指纹下仍可用的运行时。
            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            check(tempDir.renameTo(targetDir)) {
                "无法切换运行时目录：${tempDir.absolutePath} -> ${targetDir.absolutePath}"
            }

            Log.i(TAG, "Runtime $lockKey is ready at $targetDir")
            
            // 8. 异步清理旧版本逻辑可以根据需要触发
            // cleanupOldVersions()

            return targetDir
        } catch (e: Exception) {
            Log.e(TAG, "Critical failure during extraction of $lockKey", e)
            // 失败时务必清理临时目录，防止污染磁盘
            val tempDir = File(targetDir.parentFile, "${targetDir.name}.tmp")
            if (tempDir.exists()) tempDir.deleteRecursively()
            throw RuntimeException("Failed to extract runtime environment: $lockKey", e)
        } finally {
            lock.unlock()
        }
    }

    private fun getRuntimeDir(resolved: ResolvedRuntimeFingerprint): File =
        File(context.filesDir, "runtimes/$runtimeId/$version/$abi/${resolved.directoryName}")

    private fun resolveFingerprint(): ResolvedRuntimeFingerprint {
        val markerValue = when (val declared = fingerprint) {
            is RuntimeFingerprint.Sha256 -> {
                require(declared.value.matches(Regex("[0-9a-f]{64}"))) {
                    "非法 SHA-256：${declared.value}"
                }
                "sha256=${declared.value}"
            }
            is RuntimeFingerprint.AssetValue -> context.assets.open(declared.assetPath).use {
                val value = it.bufferedReader().readText().trim()
                require(value.isNotEmpty() && '\u0000' !in value) {
                    "运行时指纹资产内容非法：${declared.assetPath}"
                }
                "asset=$value"
            }
        }
        val directoryName = MessageDigest.getInstance("SHA-256")
            .digest(markerValue.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        return ResolvedRuntimeFingerprint(markerValue, directoryName)
    }

    private data class ResolvedRuntimeFingerprint(
        val markerValue: String,
        val directoryName: String,
    )
}
