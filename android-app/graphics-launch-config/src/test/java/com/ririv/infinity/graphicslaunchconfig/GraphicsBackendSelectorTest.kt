package com.ririv.infinity.graphicslaunchconfig

import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import org.junit.Assert.assertEquals
import org.junit.Test

class GraphicsBackendSelectorTest {
    @Test
    fun selectsSystemBackendWhenEglAndGlesAreAvailableInOneRoot() {
        val root = Files.createTempDirectory("graphics-launch-config").also {
            it.resolve("libEGL.so").createFile()
            it.resolve("libGLESv3.so").createFile()
        }

        assertEquals(
            GraphicsBackend.AndroidSystemEglGles,
            GraphicsBackendSelector.select(listOf(root.toFile())),
        )
    }

    @Test
    fun selectsMesaWhenSystemLibrariesAreIncomplete() {
        val root = Files.createTempDirectory("graphics-launch-config").also {
            it.resolve("libEGL.so").createFile()
            it.resolve("missing").createDirectories()
        }

        assertEquals(
            GraphicsBackend.MesaLlvmPipe,
            GraphicsBackendSelector.select(listOf(root.toFile())),
        )
    }
}
