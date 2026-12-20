package com.ririv.infinity.androidprivilege

import android.graphics.Bitmap
import android.os.Binder
import android.view.Surface
import com.ririv.infinity.virtualdisplay.AndroidDisplayOutput
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoff
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffDirection
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffTask
import com.ririv.infinity.virtualdisplay.AndroidHandoffTaskUnavailable
import com.ririv.infinity.virtualdisplay.AndroidDisplayTask
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskLocation
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import com.ririv.infinity.virtualdisplay.AndroidDisplayTasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ADB 与 SDK 共用同一份有界显示接口，调用不占用 UI 线程。 */
object RemoteDisplayOutput {
    private val releases = java.util.concurrent.Executors.newSingleThreadExecutor()
    suspend fun create(service: IDisplayPrivilegeService, surface: Surface, width: Int, height: Int,
        density: Int, refreshRate: Float, onClose: () -> Unit = {},
    ): AndroidDisplayOutput = withContext(Dispatchers.IO) {
        val owner = Binder()
        val output = service.createDisplay(surface, width, height, density, refreshRate, owner)
        val id = output.displayId
        object : AndroidDisplayOutput, AndroidDisplayHandoff {
            // 保留死亡监听令牌，不将其生命周期交给临时调用栈。
            private val lifetime = owner
            override val displayId = id
            override suspend fun attach(surface: Surface, width: Int, height: Int, density: Int) = withContext(Dispatchers.IO) {
                check(lifetime.isBinderAlive)
                output.attach(surface, width, height, density)
            }
            private val appearances = mutableMapOf<Pair<Int, String>, AndroidDisplayTask>()
            @Synchronized override fun tasks(): AndroidDisplayTasks {
                val wire = output.tasks()
                val ids = checkNotNull(wire.getIntArray("ids"))
                val components = checkNotNull(wire.getStringArrayList("components"))
                val locations = checkNotNull(wire.getStringArrayList("locations"))
                check(ids.size == components.size && ids.size == locations.size)
                val keys = ids.toList().zip(components)
                appearances.keys.retainAll(keys.toSet())
                val windows = keys.mapIndexedNotNull { index, key ->
                    val entry = appearances[key] ?: output.taskAppearance(key.first, key.second).let { appearance ->
                        val label = appearance.getString("label") ?: return@mapIndexedNotNull null
                        @Suppress("DEPRECATION")
                        val icon = appearance.getParcelable<Bitmap>("icon")
                        AndroidDisplayTask(AndroidDisplayTaskId(id, key.first), label, icon).also { appearances[key] = it }
                    }
                    entry.copy(location = AndroidDisplayTaskLocation.valueOf(locations[index]))
                }
                val focused = if (wire.containsKey("focused")) wire.getInt("focused") else null
                return AndroidDisplayTasks(windows, windows.firstOrNull { it.id.rootTaskId == focused }?.id)
            }
            override fun focusTask(id: AndroidDisplayTaskId): Boolean =
                id.displayId == displayId && output.focusTask(id.rootTaskId)
            override fun closeTask(id: AndroidDisplayTaskId): Boolean =
                id.displayId == displayId && output.closeTask(id.rootTaskId)
            override suspend fun handoffCandidate(taskId: AndroidDisplayTaskId, direction: AndroidDisplayHandoffDirection): AndroidDisplayHandoffTask =
                withContext(Dispatchers.IO) {
                    require(taskId.displayId == id)
                    val candidate = output.handoffCandidate(taskId.rootTaskId, direction == AndroidDisplayHandoffDirection.TO_PRIMARY)
                    if (!candidate.containsKey("taskId")) throw AndroidHandoffTaskUnavailable()
                    AndroidDisplayHandoffTask(id, candidate.getInt("taskId"), requireNotNull(candidate.getString("component")))
                }

            override suspend fun handoff(task: AndroidDisplayHandoffTask, direction: AndroidDisplayHandoffDirection) =
                withContext(Dispatchers.IO) {
                    require(task.originDisplayId == id)
                    output.handoffTask(task.taskId, task.component, direction == AndroidDisplayHandoffDirection.TO_PRIMARY)
                }
            private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                // Activity 销毁的调用线程可能是主线程；ADB 流关闭会写 TLS，必须交给 IO。
                releases.execute {
                    try { try { output.close() } finally { onClose() } }
                    catch (error: Exception) { android.util.Log.e("RemoteDisplayOutput", "释放副屏失败", error) }
                }
            }
        }
    }
}
