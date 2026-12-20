package com.ririv.infinity.godotplayer

import android.util.Log
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

/** Temporary packages and startup logs owned by the workspace preview. */
internal object GodotPreviewCache {
    private const val PREFIX = "godot-preview-"
    private const val TAG = "GodotPreviewCache"

    fun create(cacheDir: Path): Path = Files.createTempDirectory(cacheDir, PREFIX)

    fun removeSuperseded(active: Path) {
        try {
            Files.newDirectoryStream(active.parent, "${PREFIX}*").use { sessions ->
                for (session in sessions) {
                    if (session != active && Files.isDirectory(session, LinkOption.NOFOLLOW_LINKS)) {
                        remove(session)
                    }
                }
            }
        } catch (error: IOException) {
            Log.w(TAG, "无法遍历 Godot 预览缓存", error)
        } catch (error: DirectoryIteratorException) {
            Log.w(TAG, "无法遍历 Godot 预览缓存", error.cause)
        }
    }

    @OptIn(ExperimentalPathApi::class)
    fun remove(session: Path) {
        try {
            session.deleteRecursively()
        } catch (error: IOException) {
            Log.w(TAG, "无法删除 Godot 预览缓存：$session", error)
        }
    }
}
