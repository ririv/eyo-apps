package com.ririv.infinity.nativecli

import android.content.Context
import java.io.File

/**
 * 原生命令行工具管理器。
 * 
 * 核心职责：管理插件生命周期及可执行二进制文件的安装映射。
 */
object NativeCliManager {
    /**
     * 在 App 内部安装一个原生可执行文件。
     * 该方法会将 lib/ 目录下的 .so 伪装文件映射到 bin/ 目录下作为可直接运行的别名。
     */
    fun installExecutable(
        context: Context,
        libName: String,
        aliases: List<String>,
    ): NativeCliInstallResult {
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val libFile = File(nativeLibDir, "lib${libName}.so")
        check(libFile.isFile) { "找不到原生库文件：${libFile.absolutePath}" }

        val filesDir = context.filesDir
        val binDir = File(filesDir, "bin")
        check(binDir.mkdirs() || binDir.isDirectory) {
            "无法创建命令目录：${binDir.absolutePath}"
        }

        for (alias in aliases) {
            val symlinkFile = File(binDir, alias)
            check(NativeCliDeployer.ensureSymlink(libFile, symlinkFile)) {
                "无法安装命令 $alias"
            }
        }

        return NativeCliInstallResult(
            binDir = binDir,
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
        )
    }
}

/**
 * 原生 CLI 安装结果数据类。
 */
data class NativeCliInstallResult(
    val binDir: File,
    val nativeLibDir: File,
    val filesDir: File
)
