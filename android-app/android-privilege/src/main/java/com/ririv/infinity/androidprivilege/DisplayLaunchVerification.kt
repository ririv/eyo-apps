package com.ririv.infinity.androidprivilege

/** 启动校验只接受目标显示器上稳定可见的指定应用，绝不将主屏视为成功结果。 */
internal class DisplayLaunchVerification(private val displayId: Int, private val packageName: String) {
    private var visibleSince: Long? = null
    fun observe(tasks: List<DisplayActivityTasks.Task>, now: Long): Boolean {
        val visible = tasks.any { it.displayId == displayId && it.visible && packageName in it.packages }
        if (!visible) { visibleSince = null; return false }
        val since = visibleSince ?: now.also { visibleSince = it }
        return now - since >= 300
    }
}
