package com.ririv.infinity.webui

import com.ririv.infinity.godotplayer.GodotDisplayHandoff
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffDirection
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffTask

internal fun prepareGodotWindowHandoff(task: AndroidDisplayHandoffTask, direction: AndroidDisplayHandoffDirection) =
    when (direction) {
        AndroidDisplayHandoffDirection.TO_PRIMARY -> GodotDisplayHandoff.beginPrimary(task.originDisplayId, task.taskId)
        AndroidDisplayHandoffDirection.TO_ORIGIN -> GodotDisplayHandoff.beginReturn(task.originDisplayId, task.taskId)
    }

internal fun cancelGodotPrimaryHandoff(task: AndroidDisplayHandoffTask) =
    GodotDisplayHandoff.cancelPrimary(task.originDisplayId, task.taskId)
