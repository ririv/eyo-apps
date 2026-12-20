package com.ririv.infinity.debug

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ririv.infinity.BuildConfig
import com.ririv.infinity.agentviewport.AgentPanelState
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import java.io.File

/** 仅在 Debug 构建中注册的副屏广播调试入口。 */
class AgentViewportDebugController(
    private val activity: ComponentActivity,
    private val viewModel: AgentViewportViewModel,
) {
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!BuildConfig.DEBUG || intent?.action != ACTION) return
            val pending = goAsync()
            activity.lifecycleScope.launch {
                try {
                    execute(AgentViewportDebugCommand.fromIntent(intent))
                    pending.resultCode = Activity.RESULT_OK
                } catch (error: Exception) {
                    Log.e(TAG, "副屏调试命令执行失败 type=${error.javaClass.simpleName}", error)
                    pending.resultCode = Activity.RESULT_CANCELED
                    pending.resultData = error.message
                } finally {
                    pending.finish()
                }
            }
        }
    }

    fun start() {
        if (!BuildConfig.DEBUG || registered) return
        ContextCompat.registerReceiver(
            activity,
            receiver,
            IntentFilter(ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        registered = true
    }

    fun stop() {
        if (!registered) return
        activity.unregisterReceiver(receiver)
        registered = false
    }

    private suspend fun execute(command: AgentViewportDebugCommand) {
        val threadId = when (val target = command.target) {
            AgentViewportDebugTarget.Current -> requireNotNull(
                viewModel.state.value.activeThreadId,
            ) { "当前没有已选择的会话" }
            is AgentViewportDebugTarget.Thread -> target.threadId
        }

        when (command) {
            is AgentViewportDebugCommand.ShowBrowser -> {
                viewModel.openDebugBrowser(
                    threadId = threadId,
                    url = command.url,
                    title = command.title,
                )
                check(viewModel.setPanel(threadId, command.panel)) {
                    "副屏工作区创建后不可用"
                }
            }
            is AgentViewportDebugCommand.ShowWayland -> {
                viewModel.openWayland(
                    threadId = threadId,
                    title = command.title,
                )
                check(viewModel.setPanel(threadId, command.panel)) {
                    "副屏工作区创建后不可用"
                }
            }
            is AgentViewportDebugCommand.ShowAndroid -> {
                viewModel.openAndroidDisplay(threadId, command.title)
                check(viewModel.setPanel(threadId, command.panel)) { "Android 副屏工作区不可用" }
            }
            is AgentViewportDebugCommand.SetPanel -> check(
                viewModel.setPanel(threadId, command.panel),
            ) { "当前会话没有副屏工作区" }
            is AgentViewportDebugCommand.Windowed -> check(
                viewModel.setLayout(threadId, AgentViewportLayout.WINDOWED),
            ) { "当前会话没有副屏工作区" }
            is AgentViewportDebugCommand.Remove -> check(
                viewModel.removeThread(threadId),
            ) { "当前会话没有副屏工作区" }
            is AgentViewportDebugCommand.AndroidInfo -> {
                val geometry = viewModel.requireAndroidDisplay(threadId).geometry()
                Log.i(TAG, "Android 副屏 geometry=$geometry")
            }
            is AgentViewportDebugCommand.TraceZoom -> viewModel.beginViewportFrameTrace(threadId)
            is AgentViewportDebugCommand.AndroidInput -> {
                viewModel.requireAndroidDisplay(threadId).input(command.input, command.geometryId)
            }
            is AgentViewportDebugCommand.Snapshot -> {
                val bitmap = suspendCancellableCoroutine<android.graphics.Bitmap?> { continuation ->
                    val bound = viewModel.capturePaneSnapshot(threadId) { bitmap ->
                        if (continuation.isActive) continuation.resume(bitmap) else bitmap?.recycle()
                    }
                    if (!bound && continuation.isActive) continuation.resume(null)
                }
                checkNotNull(bitmap) { "副屏截图不可用" }
                try {
                    withContext(Dispatchers.IO) {
                        File(activity.cacheDir, "agent-viewport-debug.png").outputStream().use {
                            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    Log.i(TAG, "副屏截图已保存 ${bitmap.width}x${bitmap.height}")
                } finally { bitmap.recycle() }
            }
        }
        Log.i(TAG, "副屏调试命令已执行: ${command::class.simpleName}")
    }

    private sealed interface AgentViewportDebugTarget {
        data object Current : AgentViewportDebugTarget

        data class Thread(
            val threadId: AgentViewportThreadId,
        ) : AgentViewportDebugTarget
    }

    private sealed interface AgentViewportDebugCommand {
        val target: AgentViewportDebugTarget

        data class ShowBrowser(
            override val target: AgentViewportDebugTarget,
            val url: String,
            val title: String,
            val panel: AgentPanelState,
        ) : AgentViewportDebugCommand

        data class ShowWayland(
            override val target: AgentViewportDebugTarget,
            val title: String,
            val panel: AgentPanelState,
        ) : AgentViewportDebugCommand

        data class ShowAndroid(
            override val target: AgentViewportDebugTarget,
            val title: String,
            val panel: AgentPanelState,
        ) : AgentViewportDebugCommand

        data class SetPanel(
            override val target: AgentViewportDebugTarget,
            val panel: AgentPanelState,
        ) : AgentViewportDebugCommand

        data class Windowed(
            override val target: AgentViewportDebugTarget,
        ) : AgentViewportDebugCommand

        data class Remove(
            override val target: AgentViewportDebugTarget,
        ) : AgentViewportDebugCommand

        data class AndroidInfo(override val target: AgentViewportDebugTarget) : AgentViewportDebugCommand
        data class TraceZoom(override val target: AgentViewportDebugTarget) : AgentViewportDebugCommand
        data class AndroidInput(
            override val target: AgentViewportDebugTarget,
            val geometryId: String,
            val input: AndroidDisplayInput,
        ) : AgentViewportDebugCommand
        data class Snapshot(override val target: AgentViewportDebugTarget) : AgentViewportDebugCommand

        companion object {
            fun fromIntent(intent: Intent): AgentViewportDebugCommand {
                val target = intent.getStringExtra(THREAD_ID_EXTRA)?.let { value ->
                    AgentViewportDebugTarget.Thread(AgentViewportThreadId(value))
                } ?: AgentViewportDebugTarget.Current
                return when (val command = intent.getStringExtra(COMMAND_EXTRA)) {
                    "show" -> ShowBrowser(
                        target = target,
                        url = intent.getStringExtra(URL_EXTRA) ?: DEBUG_URL,
                        title = intent.getStringExtra(TITLE_EXTRA) ?: "副屏调试",
                        panel = parsePanel(intent.getStringExtra(PANEL_EXTRA)),
                    )
                    "show-wayland" -> ShowWayland(
                        target = target,
                        title = intent.getStringExtra(TITLE_EXTRA) ?: "Wayland 调试",
                        panel = parsePanel(intent.getStringExtra(PANEL_EXTRA)),
                    )
                    "show-android" -> ShowAndroid(
                        target = target,
                        title = intent.getStringExtra(TITLE_EXTRA) ?: "Android 副屏调试",
                        panel = parsePanel(intent.getStringExtra(PANEL_EXTRA)),
                    )
                    "panel" -> SetPanel(
                        target = target,
                        panel = parsePanel(
                            requireNotNull(intent.getStringExtra(PANEL_EXTRA)) {
                                "panel 命令缺少 panel"
                            },
                        ),
                    )
                    "windowed" -> Windowed(target)
                    "remove" -> Remove(target)
                    "android-info" -> AndroidInfo(target)
                    "trace-zoom" -> TraceZoom(target)
                    "snapshot" -> Snapshot(target)
                    "android-tap" -> AndroidInput(
                        target,
                        requireNotNull(intent.getStringExtra("geometryId")) { "缺少副屏几何标识" },
                        AndroidDisplayInput.Tap(AndroidDisplayPoint(
                            intent.getFloatExtra("x", Float.NaN),
                            intent.getFloatExtra("y", Float.NaN),
                        )),
                    )
                    "android-key" -> AndroidInput(
                        target,
                        requireNotNull(intent.getStringExtra("geometryId")) { "缺少副屏几何标识" },
                        AndroidDisplayInput.Key(intent.getIntExtra("keyCode", -1)),
                    )
                    else -> error("不支持的副屏调试命令: $command")
                }
            }

            private fun parsePanel(value: String?): AgentPanelState {
                return when (value ?: "composer") {
                    "icon" -> AgentPanelState.ICON
                    "composer" -> AgentPanelState.COMPOSER
                    "currentTurn" -> AgentPanelState.CURRENT_TURN
                    else -> error("不支持的副屏面板状态: $value")
                }
            }
        }
    }

    private companion object {
        const val ACTION = "com.ririv.infinity.debug.AGENT_VIEWPORT"
        const val COMMAND_EXTRA = "command"
        const val THREAD_ID_EXTRA = "threadId"
        const val URL_EXTRA = "url"
        const val TITLE_EXTRA = "title"
        const val PANEL_EXTRA = "panel"
        const val DEBUG_URL = "file:///android_asset/agent-viewport-debug.html"
        const val TAG = "AgentViewportDebug"
    }
}
