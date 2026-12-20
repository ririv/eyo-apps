package com.ririv.infinity.webui

import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffDirection
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffTask

internal fun prepareGodotWindowHandoff(task: AndroidDisplayHandoffTask, direction: AndroidDisplayHandoffDirection): Unit =
    error("此版本不提供内置 Godot 预览")

internal fun cancelGodotPrimaryHandoff(task: AndroidDisplayHandoffTask): Unit =
    error("此版本不提供内置 Godot 预览")
