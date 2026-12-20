package com.ririv.infinity.webui

import android.content.ComponentName
import android.content.Context
import com.ririv.infinity.LocalAdbViewModel
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoff
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffDirection
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Moves an exact task from a workspace; never looks up a task by package name. */
internal class AndroidWindowHandoff(
    private val context: Context,
    private val control: LocalAdbViewModel,
    private val viewport: AgentViewportViewModel,
) {
    private val pending = Mutex()
    suspend fun execute(thread: AgentViewportThreadId, taskId: AndroidDisplayTaskId, direction: AndroidDisplayHandoffDirection) {
        check(pending.tryLock()) { "正在移动 Android 窗口" }
        try {
            val origin = requirePane(thread)
            val binding = viewport.requireAndroidDisplay(thread)
            val transport = checkNotNull(binding as? AndroidDisplayHandoff) { "当前副屏不能移动 Android 窗口" }
            fun requireOrigin() {
                check(requirePane(thread) == origin) { "原 Android 副屏已替换" }
                control.requireDisplayBackend()
            }
            requireOrigin()
            val task = transport.handoffCandidate(taskId, direction)
            requireOrigin()
            check(viewport.requireAndroidDisplay(thread) === binding) { "原 Android 副屏已替换" }
            val component = ComponentName.unflattenFromString(task.component)
            val isGodotPreview = component != null && component.packageName == context.packageName &&
                component.className == "com.ririv.infinity.godotplayer.GodotPreviewActivity"
            withContext(NonCancellable + Dispatchers.IO) {
                if (isGodotPreview) prepareGodotWindowHandoff(task, direction)
                try {
                    transport.handoff(task, direction)
                } catch (error: Exception) {
                    if (isGodotPreview && direction == AndroidDisplayHandoffDirection.TO_PRIMARY) {
                        try { cancelGodotPrimaryHandoff(task) }
                        catch (cleanup: Exception) { error.addSuppressed(cleanup) }
                    }
                    throw error
                }
            }
        } finally { pending.unlock() }
    }

    private fun requirePane(thread: AgentViewportThreadId): UUID = checkNotNull(
        viewport.state.value.workspaces[thread]?.androidWindowInstanceId,
    ) { "原 Android 副屏已关闭" }
}
