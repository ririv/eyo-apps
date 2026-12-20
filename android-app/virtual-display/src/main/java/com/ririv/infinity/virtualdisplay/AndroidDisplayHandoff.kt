package com.ririv.infinity.virtualdisplay

enum class AndroidDisplayHandoffDirection { TO_PRIMARY, TO_ORIGIN }

class AndroidHandoffTaskUnavailable : IllegalStateException("该窗口已不在可移动的屏幕上")

data class AndroidDisplayHandoffTask(val originDisplayId: Int, val taskId: Int, val component: String) {
    init {
        require(originDisplayId > 0 && taskId > 0 && component.isNotBlank())
    }
}

/** The original display owns the handoff even while its task is on the phone screen. */
interface AndroidDisplayHandoff {
    suspend fun handoffCandidate(taskId: AndroidDisplayTaskId, direction: AndroidDisplayHandoffDirection): AndroidDisplayHandoffTask
    suspend fun handoff(task: AndroidDisplayHandoffTask, direction: AndroidDisplayHandoffDirection)
}
