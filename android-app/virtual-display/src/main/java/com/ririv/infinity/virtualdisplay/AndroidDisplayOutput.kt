package com.ririv.infinity.virtualdisplay

import android.graphics.Bitmap
import android.view.Surface

/** 显示输出的创建权限由调用方选择，浏览器与第三方 App 不共用权限来源。 */
fun interface AndroidDisplayOutputFactory {
    suspend fun create(surface: Surface, width: Int, height: Int, density: Int, refreshRate: Float): AndroidDisplayOutput
}

interface AndroidDisplayOutput : AutoCloseable {
    val displayId: Int
    suspend fun attach(surface: Surface, width: Int, height: Int, density: Int)
    fun tasks(): AndroidDisplayTasks
    fun focusTask(id: AndroidDisplayTaskId): Boolean
    fun closeTask(id: AndroidDisplayTaskId): Boolean
    override fun close()
}

data class AndroidDisplayTaskId(val displayId: Int, val rootTaskId: Int)
enum class AndroidDisplayTaskLocation { ORIGIN, PRIMARY, OTHER_DISPLAY, UNKNOWN }

data class AndroidDisplayTask(
    val id: AndroidDisplayTaskId,
    val label: String,
    val icon: Bitmap?,
    val location: AndroidDisplayTaskLocation = AndroidDisplayTaskLocation.ORIGIN,
)
data class AndroidDisplayTasks(val windows: List<AndroidDisplayTask>, val focused: AndroidDisplayTaskId?)
