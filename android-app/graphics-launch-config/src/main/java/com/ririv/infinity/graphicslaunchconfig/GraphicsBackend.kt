package com.ririv.infinity.graphicslaunchconfig

import java.io.File

/** 图形程序可使用的渲染后端；具体程序只消费这个稳定类型，不自行拼装环境变量。 */
sealed interface GraphicsBackend {
    data object AndroidSystemEglGles : GraphicsBackend
    data object MesaLlvmPipe : GraphicsBackend
}

/**
 * 选择本机图形后端。
 *
 * 系统 EGL/GLES 是首选；只有系统库不完整时才明确选择 Mesa 软件后端。
 * 这里不探测具体应用，也不把后端选择暴露给 Agent。
 */
object GraphicsBackendSelector {
    private val androidLibraryRoots = listOf(
        File("/system/lib64"),
        File("/system/lib"),
    )

    fun select(): GraphicsBackend = select(androidLibraryRoots)

    internal fun select(libraryRoots: Iterable<File>): GraphicsBackend {
        val systemEglGlesAvailable = libraryRoots.any { root ->
            root.resolve("libEGL.so").isFile && root.resolve("libGLESv3.so").isFile
        }
        return if (systemEglGlesAvailable) {
            GraphicsBackend.AndroidSystemEglGles
        } else {
            GraphicsBackend.MesaLlvmPipe
        }
    }
}
