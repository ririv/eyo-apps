package com.ririv.infinity.androidprivilege

import android.content.ComponentName
import android.os.Build

/** 读取系统任务对象而非解析 dumpsys 文本；版本差异只在这层处理。 */
internal class DisplayActivityTasks {
    data class Task(
        val id: Int, val displayId: Int, val visible: Boolean, val packages: Set<String>,
        val component: String? = null,
        val singleTaskId: Int? = null,
        val topComponent: String? = null,
    )
    private val type = Class.forName(if (Build.VERSION.SDK_INT >= 29) "android.app.ActivityTaskManager" else "android.app.ActivityManager")
    private val service = type.getMethod("getService").invoke(null)
    private val modern = Build.VERSION.SDK_INT >= 31
    private val allTasks by lazy { service.javaClass.getMethod(if (modern) "getAllRootTaskInfos" else "getAllStackInfos") }
    private val displayTasks by lazy {
        service.javaClass.getMethod(
            if (modern) "getAllRootTaskInfosOnDisplay" else "getAllStackInfosOnDisplay", Int::class.javaPrimitiveType,
        )
    }
    fun list(): List<Task> = readTasks(allTasks.invoke(service) as List<*>)
    fun primaryGuidanceTask(): Task? =
        singleVisiblePrimaryTask(readTasks(displayTasks.invoke(service, android.view.Display.DEFAULT_DISPLAY) as List<*>))
    fun onDisplay(displayId: Int): List<Task> =
        readTasks(displayTasks.invoke(service, displayId) as List<*>)
            .filter { it.displayId == displayId && it.component != null }

    private fun readTasks(infos: List<*>): List<Task> =
        infos.map { value ->
            val info = checkNotNull(value)
            val cls = info.javaClass
            val names = cls.getField(if (modern) "childTaskNames" else "taskNames").get(info) as Array<*>
            val ids = cls.getField(if (modern) "childTaskIds" else "taskIds").get(info) as IntArray
            val top = cls.getField("topActivity").get(info) as? ComponentName
            val base = if (modern) cls.getField("baseActivity").get(info) as? ComponentName
                else (names.lastOrNull() as? String)?.let(ComponentName::unflattenFromString)
            Task(cls.getField(if (modern) "taskId" else "stackId").getInt(info),
                cls.getField("displayId").getInt(info), cls.getField("visible").getBoolean(info),
                names.mapNotNull { (it as? String)?.let(ComponentName::unflattenFromString)?.packageName }.toSet(),
                base?.takeIf { top != null }?.flattenToString(), ids.singleOrNull(), top?.flattenToString())
        }
    private val focus by lazy {
        service.javaClass.getMethod(if (modern) "setFocusedRootTask" else "setFocusedStack", Int::class.javaPrimitiveType)
    }

    fun focus(displayId: Int, rootTaskId: Int): Boolean {
        val before = onDisplay(displayId)
        if (before.none { it.id == rootTaskId }) return false
        if (focusedDisplayTask(before, displayId) == rootTaskId) return true
        focus.invoke(service, rootTaskId)
        val deadline = android.os.SystemClock.uptimeMillis() + 1_000
        do {
            val current = onDisplay(displayId)
            if (focusedDisplayTask(current, displayId) == rootTaskId) return true
            if (current.none { it.id == rootTaskId }) return false
            Thread.sleep(32)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        return false
    }
    fun move(task: Task, displayId: Int) {
        service.javaClass.getMethod(if (modern) "moveRootTaskToDisplay" else "moveStackToDisplay",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(service, task.id, displayId)
    }

    private val removeTask by lazy { service.javaClass.getMethod("removeTask", Int::class.javaPrimitiveType) }
    fun remove(taskId: Int): Boolean = removeTask.invoke(service, taskId) as Boolean
}

/** 系统按从前到后的顺序返回根任务；首个可见任务才是前台。 */
internal fun focusedDisplayTask(tasks: List<DisplayActivityTasks.Task>, displayId: Int): Int? =
    tasks.firstOrNull { it.displayId == displayId && it.visible && it.component != null }?.id

// 分屏和画中画可能同时暴露多个目标，不能凭列表顺序给全屏标注选一个。
internal fun singleVisiblePrimaryTask(tasks: List<DisplayActivityTasks.Task>): DisplayActivityTasks.Task? =
    tasks.singleOrNull { it.displayId == android.view.Display.DEFAULT_DISPLAY && it.visible }
        ?.takeIf { it.topComponent != null }
