package com.ririv.infinity.nativecli

import android.system.Os
import android.util.Log
import java.io.File

/**
 * 原生命令行工具底层工具类。
 * 提供符号链接管理、安装状态校验等基础 IO 功能。
 */
object NativeCliDeployer {
    private const val TAG = "NativeCliUtils"

    /**
     * 确保符号链接存在且指向正确的目标。
     * 如果目标路径已存在文件或错误的链接，则会先将其删除并重新创建。
     */
    fun ensureSymlink(target: File, link: File): Boolean {
        val existingTarget = try {
            Os.readlink(link.absolutePath)
        } catch (e: Exception) {
            null
        }
        
        // 如果链接已经正确指向目标，直接返回
        if (existingTarget == target.absolutePath) {
            return true
        }
        
        // 如果存在旧链接或文件，先清理
        if (existingTarget != null || link.exists()) {
            if (!link.delete()) {
                Log.e(TAG, "无法删除现有的文件或链接: ${link.absolutePath}")
                return false
            }
        }
        
        return try {
            Os.symlink(target.absolutePath, link.absolutePath)
            Log.i(TAG, "创建符号链接: ${link.absolutePath} -> ${target.absolutePath}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "创建符号链接失败: ${link.absolutePath}", e)
            false
        }
    }

    /**
     * 根据标记文件检查是否可以跳过安装步骤。
     * 用于避免重复执行昂贵的初始化操作。
     */
    fun shouldSkipSetup(
        markerFile: File,
        markerValue: String,
        requireNonEmptyDir: File? = null
    ): Boolean {
        val existingMarker = runCatching { markerFile.readText() }.getOrNull()
        if (existingMarker != markerValue) return false
        
        if (requireNonEmptyDir != null) {
            val hasFiles = requireNonEmptyDir.listFiles()?.isNotEmpty() == true
            if (!hasFiles) return false
        }
        return true
    }

    /**
     * 将标记值写入文件，记录成功的安装步骤。
     */
    fun writeSetupMarker(markerFile: File, markerValue: String) {
        runCatching { markerFile.writeText(markerValue) }
            .onFailure { Log.w(TAG, "写入标记文件失败: ${markerFile.absolutePath}", it) }
    }
}
