package com.ririv.infinity.godotplayer

import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/** Reads only the configured icon from a staged archive; never extracts project entries to disk. */
internal object GodotPackIconEntry {
    private const val MAX_BYTES = 1_048_576
    private const val PCK_MAGIC = 0x43504447
    private const val PCK_V2_DIRECTORY = 96L
    private const val DIR_ENCRYPTED_OR_SPARSE = 0b101
    private const val FILE_ENCRYPTED_REMOVED_OR_DELTA = 0b111

    fun read(pack: File, resource: String): ByteArray? {
        if (!resource.startsWith("res://")) return null
        val path = resource.removePrefix("res://")
        if (path.any { it == '\\' || it == '\u0000' } ||
            path.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        return when (pack.extension) {
            "zip" -> ZipFile(pack).use { zip ->
                val entry = zip.getEntry(path)?.takeUnless { it.isDirectory } ?: return null
                if (entry.size !in 1L..MAX_BYTES.toLong()) return null
                DataInputStream(zip.getInputStream(entry)).use { source ->
                    ByteArray(entry.size.toInt()).also(source::readFully)
                }
            }
            "pck" -> RandomAccessFile(pack, "r").use { it.readPck(path) }
            else -> null
        }
    }

    // 对应 Godot 4.7 core/io/file_access_pack.cpp 的独立 PCK v2/v3/v4 明文索引。
    private fun RandomAccessFile.readPck(wanted: String): ByteArray? {
        val size = length()
        if (size < 40 || littleInt() != PCK_MAGIC) return null
        val version = littleInt()
        if (version !in 2..4) return null
        seek(20)
        if ((littleInt() and DIR_ENCRYPTED_OR_SPARSE) != 0) return null
        val fileBase = littleLong()
        val directory = if (version == 2) PCK_V2_DIRECTORY else littleLong()
        if (fileBase !in 0..size || directory !in 32..(size - 4)) return null
        seek(directory)
        val entries = littleInt()
        if (entries !in 0..250_000) return null
        repeat(entries) {
            if (size - filePointer < 4) return null
            val nameLength = littleInt()
            if (nameLength !in 1..4_096 || size - filePointer < nameLength + 36L) return null
            val name = ByteArray(nameLength).also(::readFully).toString(Charsets.UTF_8)
                .trimEnd('\u0000').removePrefix("res://")
            if (name != wanted) {
                seek(filePointer + 36)
            } else {
                val offset = littleLong()
                val length = littleLong()
                seek(filePointer + 16) // MD5 字段。
                if ((littleInt() and FILE_ENCRYPTED_REMOVED_OR_DELTA) != 0) return null
                if (offset !in 0..(size - fileBase) || length !in 1L..MAX_BYTES.toLong() ||
                    length > size - fileBase - offset) return null
                seek(fileBase + offset)
                return ByteArray(length.toInt()).also(::readFully)
            }
        }
        return null
    }

    private fun RandomAccessFile.littleInt() = Integer.reverseBytes(readInt())
    private fun RandomAccessFile.littleLong() = java.lang.Long.reverseBytes(readLong())
}
