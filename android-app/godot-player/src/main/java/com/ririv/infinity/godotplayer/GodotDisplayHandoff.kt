package com.ririv.infinity.godotplayer

import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicReference

/** Authorizes only the Godot task created for the current preview archive. */
object GodotDisplayHandoff {
    private data class Preview(val displayId: Int, val taskId: Int, val pack: File)
    private val current = AtomicReference<Preview>()

    internal fun register(displayId: Int, taskId: Int, pack: File) {
        require(displayId > 0 && taskId > 0)
        current.set(Preview(displayId, taskId, pack))
    }

    private fun preview(displayId: Int, taskId: Int): Preview =
        checkNotNull(current.get()?.takeIf { it.displayId == displayId && it.taskId == taskId }) {
            "找不到此会话的 Godot 预览任务，不能移动到其它屏幕"
        }

    fun beginPrimary(displayId: Int, taskId: Int) = preview(displayId, taskId).withPermit { record ->
        check(record.phase == null) { "Godot 上一次跨屏还未完成" }
        record.write(GodotHandoffPhase.TO_PRIMARY)
    }

    fun beginReturn(displayId: Int, taskId: Int) = preview(displayId, taskId).withPermit { record ->
        when (record.phase) {
            GodotHandoffPhase.ON_PRIMARY -> record.write(GodotHandoffPhase.TO_ORIGIN)
            GodotHandoffPhase.TO_ORIGIN -> Unit
            else -> error("Godot 尚未确认进入主屏")
        }
    }

    fun cancelPrimary(displayId: Int, taskId: Int) = preview(displayId, taskId).withPermit { record ->
        if (record.phase == GodotHandoffPhase.TO_PRIMARY) record.clear()
    }

    internal fun observeDisplay(pack: File, displayId: Int, taskId: Int, actual: Int?): Boolean =
        Preview(displayId, taskId, pack).withPermit { record ->
            when (godotDisplayDecision(displayId, actual, record.phase)) {
                GodotDisplayDecision.ALLOW -> true
                GodotDisplayDecision.CONFIRM_PRIMARY -> {
                    record.write(GodotHandoffPhase.ON_PRIMARY)
                    true
                }
                GodotDisplayDecision.CONFIRM_ORIGIN -> {
                    // 系统服务先更新任务所在屏，Activity 稍后才收到配置；只有播放器收到原副屏才撤销主屏许可。
                    record.clear()
                    true
                }
                GodotDisplayDecision.REJECT -> false
            }
        }

    private class Permit(private val file: AtomicFile, private val identity: String) {
        val phase: GodotHandoffPhase?
            get() {
                val stored = try { file.readFully().decodeToString() }
                    catch (_: FileNotFoundException) { return null }
                return GodotHandoffPhase.entries.singleOrNull { stored == "$identity:${it.name}" }
            }

        fun write(phase: GodotHandoffPhase) {
            val stream = file.startWrite()
            try {
                stream.write("$identity:${phase.name}".toByteArray())
                file.finishWrite(stream)
            } catch (error: IOException) {
                file.failWrite(stream)
                throw error
            }
        }

        fun clear() = file.delete()
    }

    // 宿主和 Godot 预览分属两个进程；AtomicFile 保护内容，文件锁保护读后更新的顺序。
    @Synchronized private fun <T> Preview.withPermit(block: (Permit) -> T): T {
        val directory = requireNotNull(pack.parentFile)
        return RandomAccessFile(File(directory, "main-display-permit.lock"), "rw").use { handle ->
            handle.channel.lock().use {
                block(Permit(AtomicFile(File(directory, "main-display-permit")), "$displayId:$taskId"))
            }
        }
    }
}
