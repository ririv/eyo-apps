package com.ririv.infinity.androidprivilege

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskLocation

/** 仅在已授权 shell/root 服务创建；不向普通应用申请系统签名权限。 */
internal class TrustedDisplayOutput(private val context: Context, ownerUid: Int, surface: Surface,
    width: Int, height: Int, density: Int, refreshRate: Float, private val owner: IBinder,
    private val requireCaller: () -> Unit,
) : IDisplayOutput.Stub(), AutoCloseable {
    private enum class State { OPEN, CLOSED }
    private var state = State.OPEN
    init { check(Build.VERSION.SDK_INT >= 30) { "Android App 可信副屏需要 Android 11 或以上" } }
    private val manager = context.getSystemService(DisplayManager::class.java)
    // AOSP DisplayManager 中隐藏的系统标志；shell 拥有 ADD_TRUSTED_DISPLAY 权限。
    // 1 shl 8：副屏移除时结束仍在该屏的任务，不把它们挪到主屏。
    private val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or (1 shl 10) or (1 shl 8) or
        (if (Build.VERSION.SDK_INT >= 34) (1 shl 14) or (1 shl 16) else 0)
    private val display = checkNotNull(if (Build.VERSION.SDK_INT >= 34) {
        manager.createVirtualDisplay(VirtualDisplayConfig.Builder("InfinityAndroidApps:$ownerUid", width, height, density)
            .setFlags(flags).setSurface(surface).setRequestedRefreshRate(refreshRate).build())
    } else manager.createVirtualDisplay("InfinityAndroidApps:$ownerUid", width, height, density, surface, flags))
    private val death = IBinder.DeathRecipient { release() }
    init {
        try { owner.linkToDeath(death, 0) } catch (error: Exception) { display.release(); throw error }
    }
    @Synchronized override fun getDisplayId(): Int { requireCaller(); check(state == State.OPEN) { "显示输出已关闭" }; return display.display.displayId }
    @Synchronized override fun attach(surface: Surface, width: Int, height: Int, density: Int) {
        requireCaller()
        check(state == State.OPEN) { "显示输出已关闭" }
        require(width > 0 && height > 0 && density > 0)
        display.resize(width, height, density)
        display.surface = surface
    }
    private val activityTasks by lazy(::DisplayActivityTasks)
    private var ownedTasks = emptySet<DisplayTaskKey>()

    private fun observeTasks(origin: Int, tasks: List<DisplayActivityTasks.Task>) =
        displayTaskMembership(origin, ownedTasks, tasks).also { ownedTasks = it.keys }

    @Synchronized override fun handoffCandidate(rootTaskId: Int, toPrimary: Boolean): Bundle {
        val id = displayId
        val identity = Binder.clearCallingIdentity()
        return try {
            val task = handoffSelection(id, rootTaskId, toPrimary) ?: return Bundle.EMPTY
            Bundle().apply {
                putInt("taskId", task.id)
                putString("component", task.component)
            }
        } finally { Binder.restoreCallingIdentity(identity) }
    }

    @Synchronized override fun handoffTask(rootTaskId: Int, component: String, toPrimary: Boolean) {
        val id = displayId
        val identity = Binder.clearCallingIdentity()
        try {
            // 从显示状态卡到执行移动之间，系统可能已关闭或再次移动该窗口；执行前必须重新核对。
            val selected = checkNotNull(handoffSelection(id, rootTaskId, toPrimary)) { "原 Android 窗口已不在可移动的屏幕上" }
            check(selected == DisplayTaskKey(rootTaskId, component)) { "Android 窗口已变化，请重新选择" }
            val source = if (toPrimary) id else Display.DEFAULT_DISPLAY
            val target = if (toPrimary) Display.DEFAULT_DISPLAY else id
            val current = checkNotNull(activityTasks.onDisplay(source).singleOrNull {
                it.id == selected.id && it.component == selected.component
            }) { "原 Android 窗口已关闭" }
            activityTasks.move(current, target)
            val deadline = SystemClock.uptimeMillis() + 2000
            do {
                if (activityTasks.onDisplay(target).any { it.id == selected.id && it.component == selected.component }) {
                    return
                }
                Thread.sleep(32)
            } while (SystemClock.uptimeMillis() < deadline)
            error("系统没有把原 Android 窗口移到指定屏幕")
        } finally { Binder.restoreCallingIdentity(identity) }
    }

    private fun handoffSelection(id: Int, rootTaskId: Int, toPrimary: Boolean): DisplayTaskKey? {
        val tasks = activityTasks.list()
        val membership = observeTasks(id, tasks)
        val requiredLocation = if (toPrimary) AndroidDisplayTaskLocation.ORIGIN else AndroidDisplayTaskLocation.PRIMARY
        if (toPrimary && focusedDisplayTask(tasks, id) != rootTaskId) return null
        return membership.entries.singleOrNull { it.key.id == rootTaskId && it.value == requiredLocation }?.key
    }

    @Synchronized override fun tasks(): Bundle {
        val id = displayId
        val identity = Binder.clearCallingIdentity()
        return try {
            // 同一次系统读数同时确定归属与位置，避免跨两次查询误报窗口关闭。
            val tasks = activityTasks.list()
            val membership = observeTasks(id, tasks)
            Bundle().apply {
                putIntArray("ids", membership.keys.map { it.id }.toIntArray())
                putStringArrayList("components", ArrayList(membership.keys.map { it.component }))
                putStringArrayList("locations", ArrayList(membership.values.map { it.name }))
                focusedDisplayTask(tasks, id)?.let { putInt("focused", it) }
            }
        } finally { Binder.restoreCallingIdentity(identity) }
    }

    @Synchronized override fun taskAppearance(rootTaskId: Int, component: String): Bundle {
        requireCaller()
        check(state == State.OPEN) { "显示输出已关闭" }
        val identity = Binder.clearCallingIdentity()
        return try {
            // 只允许查询已从本输出观察到的任务，移动后仍能取回同一气泡的图标。
            if (DisplayTaskKey(rootTaskId, component) !in ownedTasks) return Bundle.EMPTY
            val name = checkNotNull(ComponentName.unflattenFromString(component))
            val packages = context.packageManager
            val activity = try { packages.getActivityInfo(name, 0) }
                catch (_: PackageManager.NameNotFoundException) { return Bundle.EMPTY }
            val drawable = activity.loadIcon(packages)
            val icon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val factor = 96f / maxOf(drawable.intrinsicWidth, drawable.intrinsicHeight, 1)
            val width = (drawable.intrinsicWidth * factor).toInt().coerceIn(1, 96)
            val height = (drawable.intrinsicHeight * factor).toInt().coerceIn(1, 96)
            val left = (96 - width) / 2
            val top = (96 - height) / 2
            drawable.setBounds(left, top, left + width, top + height)
            drawable.draw(Canvas(icon))
            Bundle().apply {
                putString("label", activity.loadLabel(packages).toString())
                putParcelable("icon", icon)
            }
        } finally { Binder.restoreCallingIdentity(identity) }
    }

    override fun focusTask(rootTaskId: Int): Boolean {
        val id = displayId
        val identity = Binder.clearCallingIdentity()
        return try { activityTasks.focus(id, rootTaskId) }
        finally { Binder.restoreCallingIdentity(identity) }
    }

    @Synchronized override fun closeTask(rootTaskId: Int): Boolean {
        val origin = displayId
        val identity = Binder.clearCallingIdentity()
        return try {
            val tasks = activityTasks.list()
            val target = closableDisplayTask(origin, ownedTasks, tasks, rootTaskId) ?: return false
            val leaf = requireNotNull(target.singleTaskId)
            if (!activityTasks.remove(leaf)) return false
            val deadline = SystemClock.uptimeMillis() + 2_000
            do {
                val remaining = activityTasks.list()
                if (remaining.none { it.id == target.id && (it.singleTaskId == leaf || it.component == target.component) }) {
                    observeTasks(origin, remaining)
                    return true
                }
                Thread.sleep(32)
            } while (SystemClock.uptimeMillis() < deadline)
            false
        } finally { Binder.restoreCallingIdentity(identity) }
    }
    @Synchronized private fun release() {
        if (state == State.CLOSED) return
        state = State.CLOSED
        owner.unlinkToDeath(death, 0)
        display.release()
    }
    override fun close() { requireCaller(); release() }
}
