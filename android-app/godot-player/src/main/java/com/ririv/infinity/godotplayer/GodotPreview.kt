package com.ririv.infinity.godotplayer

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.core.os.BundleCompat
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface GodotPreviewSource {
    data class Project(val directory: File) : GodotPreviewSource
    data class Pack(val file: File) : GodotPreviewSource
}

sealed interface GodotPreviewResult {
    data class Started(val log: String) : GodotPreviewResult
    data class Failed(val reason: String, val log: String) : GodotPreviewResult
}

data class GodotPreviewTaskIcon(val displayId: Int, val taskId: Int, val icon: Bitmap?)

internal object GodotPreview {
    const val EXTRA_RESULT = "com.ririv.infinity.godotplayer.PREVIEW_RESULT"
    const val EXTRA_REASON = "com.ririv.infinity.godotplayer.PREVIEW_FAILURE"
    const val EXTRA_TASK_ICON_REPORT = "com.ririv.infinity.godotplayer.PREVIEW_TASK_ICON_REPORT"
    const val EXTRA_TASK_ID = "taskId"
    const val EXTRA_DISPLAY = "displayId"
    const val EXTRA_TASK_ICON = "icon"
    const val STARTED = 1
    const val FAILED = 2
    const val ATTACHED = 3
    private const val MAX_LOG_BYTES = 8192
    private val launchLock = Mutex()
    // 回执都在主线程分发；启动另一个项目后不再接受被替换播放器的图标回执。
    private var activeIconReceiver: ResultReceiver? = null

    private enum class LaunchState {
        Preparing,
        HandedOff,
    }

    private sealed interface LaunchEvent {
        data class Attached(val displayId: Int, val taskId: Int) : LaunchEvent
        data object Started : LaunchEvent
        data class Failed(val reason: String) : LaunchEvent
    }

    suspend fun run(
        context: Context,
        source: GodotPreviewSource,
        onTaskIcon: (GodotPreviewTaskIcon) -> Unit,
        prepareDisplay: suspend () -> Int,
    ): GodotPreviewResult = launchLock.withLock {
        withContext(Dispatchers.IO) {
            val session = GodotPreviewCache.create(context.cacheDir.toPath())
            val events = Channel<LaunchEvent>(capacity = 2)
            var state = LaunchState.Preparing
            try {
                val pack = GodotProjectArchive.write(session.toFile(), source)
                val log = session.resolve("godot.log").toFile()
                val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                        val event = when (resultCode) {
                            ATTACHED -> {
                                val display = resultData?.getInt(EXTRA_DISPLAY, -1) ?: -1
                                val task = resultData?.getInt(EXTRA_TASK_ID, -1) ?: -1
                                if (display > 0 && task > 0) LaunchEvent.Attached(display, task)
                                else LaunchEvent.Failed("Godot 未报告有效的副屏任务")
                            }
                            STARTED -> LaunchEvent.Started
                            FAILED -> LaunchEvent.Failed(
                                resultData?.getString(EXTRA_REASON) ?: "Godot 在进入主循环前停止了",
                            )
                            else -> LaunchEvent.Failed("未知的 Godot 预览状态：$resultCode")
                        }
                        events.trySend(event)
                    }
                }

                withContext(Dispatchers.Main.immediate) {
                    val displayId = prepareDisplay()
                    val icons = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                            if (activeIconReceiver !== this || resultCode != displayId || resultData == null) return
                            val taskId = resultData.getInt(EXTRA_TASK_ID, -1)
                            if (taskId <= 0) return
                            onTaskIcon(GodotPreviewTaskIcon(
                                displayId, taskId, BundleCompat.getParcelable(resultData, EXTRA_TASK_ICON, Bitmap::class.java),
                            ))
                        }
                    }
                    activeIconReceiver = icons
                    GodotPlayer.start(context, pack, GodotPreviewLaunch(displayId, log, receiver, icons))
                    state = LaunchState.HandedOff
                }
                val result = withTimeoutOrNull(25_000) {
                    val first = events.receive()
                    if (first is LaunchEvent.Attached) {
                        GodotDisplayHandoff.register(first.displayId, first.taskId, pack)
                        // 新播放器已进入目标副屏，旧实例已退出。
                        GodotPreviewCache.removeSuperseded(session)
                        events.receive()
                    } else first
                }
                val output = readLog(log)
                when (result) {
                    LaunchEvent.Started -> GodotPreviewResult.Started(output)
                    is LaunchEvent.Failed -> GodotPreviewResult.Failed(result.reason, output)
                    null -> GodotPreviewResult.Failed("Godot 在 25 秒内未报告启动结果，请查看副屏", output)
                    is LaunchEvent.Attached -> GodotPreviewResult.Failed("Godot 重复报告了副屏接手状态", output)
                }
            } finally {
                events.cancel()
                if (state == LaunchState.Preparing) GodotPreviewCache.remove(session)
            }
        }
    }

    private fun readLog(log: File): String {
        if (!log.isFile) return ""
        return RandomAccessFile(log, "r").use { input ->
            val size = input.length()
            val count = minOf(size, MAX_LOG_BYTES.toLong()).toInt()
            input.seek(size - count)
            val bytes = ByteArray(count)
            input.readFully(bytes)
            bytes.toString(Charsets.UTF_8).trim()
        }
    }
}
