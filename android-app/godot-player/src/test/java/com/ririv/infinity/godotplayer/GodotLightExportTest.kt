package com.ririv.infinity.godotplayer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GodotLightExportTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun sourceContainsEditableFilesButNotImportsCredentialsOrBuilds(): Unit = runBlocking {
        val project = project()
        val output = project.directory.resolve("exports/puzzle-source.zip")
        GodotLightExport.write(project, output, GodotLightExport.Format.Source)
        ZipFile(output).use { zip ->
            assertEquals(setOf("main.tscn", "project.godot", "export_presets.cfg"), zip.entries().asSequence().map { it.name }.toSet())
        }
    }

    @Test fun webUsesTemplateAndContainsTheSameDataAsPackFormat(): Unit = runBlocking {
        val project = project()
        val pack = folder.root.resolve("puzzle.pck")
        val output = folder.root.resolve("puzzle-web.zip")
        GodotLightExport.write(project, pack, GodotLightExport.Format.Pack)
        GodotLightExport.write(project, output, fakeWebTemplate())
        val names = RandomAccessFile(pack, "r").use { input ->
            assertEquals(0x47445043, input.readInt())
            input.seek(32)
            input.seek(java.lang.Long.reverseBytes(input.readLong()))
            List(Integer.reverseBytes(input.readInt())) {
                val name = ByteArray(Integer.reverseBytes(input.readInt())).also(input::readFully)
                input.skipBytes(36)
                name.decodeToString().trimEnd('\u0000')
            }
        }
        assertEquals(setOf(".godot/imported/texture.ctex", "main.tscn", "project.godot"), names.toSet())
        ZipFile(output).use { zip ->
            assertTrue(zip.getInputStream(zip.getEntry("game.pck")).use { it.readBytes() }.contentEquals(pack.readBytes()))
            assertTrue(zip.getInputStream(zip.getEntry("index.html")).use { it.reader().readText() }.contains("\"mainPack\":\"game.pck\""))
            assertTrue(zip.entries().asSequence().any { it.name == "godot.audio.worklet.js" })
            assertFalse(zip.entries().asSequence().any { it.name == "godot.html" })
        }
    }

    private fun project(): GodotPreviewSource.Project = GodotPreviewSource.Project(folder.newFolder("game").apply {
        file("project.godot", "config_version=5")
        file("main.tscn", "[gd_scene format=3]")
        file("export_presets.cfg", "[preset.0]")
        file(".godot/imported/texture.ctex", "texture")
        file(".godot/export_credentials.cfg", "not public")
        file(".env", "not public")
        file("previous.zip", "old export")
    })

    private fun File.file(path: String, contents: String) = resolve(path).apply {
        requireNotNull(parentFile).mkdirs()
        writeText(contents)
    }

    private fun fakeWebTemplate(): GodotLightExport.Format.Web {
        val contents = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                for ((name, value) in mapOf(
                    "godot.html" to "<html><script>const GODOT_CONFIG = \$GODOT_CONFIG;</script></html>",
                    "godot.wasm" to "wasm", "godot.js" to "js", "godot.audio.worklet.js" to "audio",
                    "godot.audio.position.worklet.js" to "position",
                )) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value.encodeToByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        return GodotLightExport.Format.Web { name ->
            ByteArrayInputStream(if (name == "godot-web-template.zip") contents else "Godot license".encodeToByteArray())
        }
    }
}
