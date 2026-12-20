package com.ririv.infinity.godotplayer

import java.nio.file.Files
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GodotPreviewCacheTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `接手新预览后只清理旧预览的包和日志`() {
        val root = temporary.root.toPath()
        val oldProject = GodotPreviewCache.create(root)
        oldProject.resolve("project.zip").writeText("old project")
        oldProject.resolve("godot.log").writeText("old log")
        val oldPack = GodotPreviewCache.create(root)
        oldPack.resolve("project.pck").writeText("old pack")
        val active = GodotPreviewCache.create(root)
        active.resolve("project.pck").writeText("active pack")
        active.resolve("godot.log").writeText("active log")
        val pickedPack = root.resolve("godot-pack-picker.pck")
        pickedPack.writeText("picked pack")

        GodotPreviewCache.removeSuperseded(active)

        assertFalse(Files.exists(oldProject))
        assertFalse(Files.exists(oldPack))
        assertEquals("active pack", active.resolve("project.pck").readText())
        assertEquals("active log", active.resolve("godot.log").readText())
        assertEquals("picked pack", pickedPack.readText())
    }

    @Test
    fun `清理未交接的目录时保留当前包`() {
        val root = temporary.root.toPath()
        val active = GodotPreviewCache.create(root)
        active.resolve("project.pck").writeText("active pack")
        val preparing = GodotPreviewCache.create(root)
        preparing.resolve("project.zip").writeText("incomplete project")

        GodotPreviewCache.remove(preparing)

        assertFalse(Files.exists(preparing))
        assertEquals("active pack", active.resolve("project.pck").readText())
    }
}
