package com.ririv.infinity.godotplayer

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GodotPackIconEntryTest {
    @get:Rule val directory = TemporaryFolder()

    private val icon = byteArrayOf(1, 2, 3)

    @Test
    fun zipReadsOnlyTheDeclaredResourceAndRejectsOversizedEntries() {
        val pack = directory.newFile("game.zip")
        ZipOutputStream(pack.outputStream()).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("icon.png", byteArrayOf(4))
            entry("art/selected.png", icon)
            entry("art/oversized.png", ByteArray(1_048_577))
        }
        assertArrayEquals(icon, GodotPackIconEntry.read(pack, "res://art/selected.png"))
        assertNull(GodotPackIconEntry.read(pack, "res://art/missing.png"))
        assertNull(GodotPackIconEntry.read(pack, "res://art/../icon.png"))
        assertNull(GodotPackIconEntry.read(pack, "res://art/oversized.png"))
    }

    @Test
    fun pckReadsV2V3AndV4DirectoryLayouts() {
        for (version in 2..4) {
            val pack = directory.newFile("game-$version.pck")
            writePck(pack, version)
            assertArrayEquals(icon, GodotPackIconEntry.read(pack, "res://art/selected.png"))
            assertNull(GodotPackIconEntry.read(pack, "res://icon.png"))
        }
    }

    @Test
    fun pckRejectsTruncatedDirectoryAndInvalidDataRanges() {
        val pack = directory.newFile("broken.pck")
        writePck(pack, 4, offset = Long.MAX_VALUE)
        assertNull(GodotPackIconEntry.read(pack, "res://art/selected.png"))
        writePck(pack, 4, truncate = true)
        assertNull(GodotPackIconEntry.read(pack, "res://art/selected.png"))
        writePck(pack, 4, size = 1_048_577)
        assertNull(GodotPackIconEntry.read(pack, "res://art/selected.png"))
    }

    private fun writePck(file: File, version: Int, offset: Long = 0, size: Long = 3, truncate: Boolean = false) {
        val directoryOffset = if (version == 2) 96 else 259
        val bytes = ByteBuffer.allocate(400).order(ByteOrder.LITTLE_ENDIAN)
        bytes.putInt(0x43504447).putInt(version)
        bytes.putInt(4).putInt(7).putInt(2).putInt(0).putLong(256)
        if (version != 2) bytes.putLong(directoryOffset.toLong())
        bytes.position(256)
        bytes.put(icon)
        bytes.position(directoryOffset)
        bytes.putInt(1)
        val path = "res://art/selected.png\u0000".toByteArray()
        bytes.putInt(path.size).put(path).putLong(offset).putLong(size)
        bytes.put(ByteArray(16)).putInt(0)
        val fileSize = if (truncate) directoryOffset + 6 else maxOf(259, bytes.position())
        file.writeBytes(bytes.array().copyOf(fileSize))
    }
}
