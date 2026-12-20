package com.ririv.infinity.androidprivilege

import android.view.Display
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskLocation

internal data class DisplayTaskKey(val id: Int, val component: String)

/** Android 删除容器会连同其中的任务一起关掉，所以只接受身份匹配的单个实际任务。 */
internal fun closableDisplayTask(
    origin: Int, owned: Set<DisplayTaskKey>, tasks: List<DisplayActivityTasks.Task>, rootTaskId: Int,
): DisplayActivityTasks.Task? {
    val identity = owned.singleOrNull { it.id == rootTaskId } ?: return null
    return tasks.singleOrNull {
        it.id == identity.id && it.component == identity.component && it.singleTaskId != null &&
            (it.displayId == origin || it.displayId == Display.DEFAULT_DISPLAY)
    }
}

/** 只追踪实际出现在本副屏的根任务；从不按包名认领主屏上的任务。 */
internal fun displayTaskMembership(
    origin: Int,
    previouslyOwned: Set<DisplayTaskKey>,
    tasks: List<DisplayActivityTasks.Task>,
): Map<DisplayTaskKey, AndroidDisplayTaskLocation> = buildMap {
    val ownedById = previouslyOwned.associateBy(DisplayTaskKey::id)
    for (task in tasks) {
        val key = task.component?.let { DisplayTaskKey(task.id, it) }
        if (key == null) {
            // 跨屏时系统仍可能报告根任务，但暂时没有组件；此时不能判定窗口已关闭。
            ownedById[task.id]?.let { put(it, AndroidDisplayTaskLocation.UNKNOWN) }
        } else if (task.displayId == origin || key in previouslyOwned) {
            // 系统也能移动窗口，不能靠按钮的点击记录推断。核对原任务与组件，避免认错同一应用的另一个窗口。
            put(key, when (task.displayId) {
                origin -> AndroidDisplayTaskLocation.ORIGIN
                Display.DEFAULT_DISPLAY -> AndroidDisplayTaskLocation.PRIMARY
                else -> AndroidDisplayTaskLocation.OTHER_DISPLAY
            })
        }
    }
}
