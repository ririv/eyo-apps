package com.ririv.infinity.godotplayer

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Writes the unencrypted Godot 4.7 PCK format for a prepared project. */
internal object GodotResourcePack {
    private data class Entry(val name: String, val offset: Long, val size: Long, val checksum: ByteArray)

    suspend fun write(target: File, files: List<Pair<String, Path>>) {
        val scope = currentCoroutineContext()
        RandomAccessFile(target, "rw").use { pack ->
            pack.setLength(0)
            pack.write("GDPC".encodeToByteArray())
            pack.intLe(4)
            pack.intLe(4)
            pack.intLe(7)
            pack.intLe(2)
            // Godot 4.7 的相对偏移格式：先写数据区，目录留在文件末尾。
            pack.intLe(2)
            val offsets = pack.filePointer
            pack.write(ByteArray(16 + 64))
            pack.align(32)
            val dataStart = pack.filePointer
            val buffer = ByteArray(64 * 1024)
            val entries = files.map { (name, path) ->
                val start = pack.filePointer
                val digest = MessageDigest.getInstance("MD5")
                DigestInputStream(Files.newInputStream(path), digest).use { source ->
                    while (true) {
                        scope.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        pack.write(buffer, 0, count)
                    }
                }
                Entry(name, start - dataStart, pack.filePointer - start, digest.digest()).also { pack.align(32) }
            }
            val directoryStart = pack.filePointer
            pack.intLe(entries.size)
            for (entry in entries) {
                val name = entry.name.encodeToByteArray()
                val padding = (4 - name.size % 4) % 4
                pack.intLe(name.size + padding)
                pack.write(name)
                pack.write(ByteArray(padding))
                pack.longLe(entry.offset)
                pack.longLe(entry.size)
                pack.write(entry.checksum)
                pack.intLe(0)
            }
            pack.seek(offsets)
            pack.longLe(dataStart)
            pack.longLe(directoryStart)
        }
    }

    private fun RandomAccessFile.align(size: Int) = write(ByteArray(((size - filePointer % size) % size).toInt()))
    private fun RandomAccessFile.intLe(value: Int) = writeInt(Integer.reverseBytes(value))
    private fun RandomAccessFile.longLe(value: Long) = writeLong(java.lang.Long.reverseBytes(value))
}
