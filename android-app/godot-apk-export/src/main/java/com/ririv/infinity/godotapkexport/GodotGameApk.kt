package com.ririv.infinity.godotapkexport

import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Builds an unsigned standalone APK from a runtime-free shell and Eyo Player's native libraries. */
internal object GodotGameApk {
    private const val MANIFEST = "AndroidManifest.xml"
    private const val RESOURCE_TABLE = "resources.arsc"
    private val runtimeLibraries = listOf("libgodot_android.so", "libc++_shared.so")
        .map { "lib/arm64-v8a/$it" }

    fun write(
        template: ZipFile,
        player: ZipFile,
        pack: File,
        applicationId: String,
        label: String,
        output: File,
    ) {
        val packName = "infinity_project.${pack.extension}"
        val commandLine = commandLine("--main-pack", "res://$packName")
        val manifest = requireNotNull(template.getEntry(MANIFEST)) { "游戏模板缺少 AndroidManifest.xml" }
        val gameManifest = template.getInputStream(manifest).use { GodotGameManifest.forGame(it.readBytes(), applicationId, label) }
        val count = ApkOutputStream(output.outputStream().buffered())
        ZipOutputStream(count).use { zip ->
            template.entries().asSequence().filterNot {
                it.isDirectory || it.name in setOf(MANIFEST, "assets/_cl_") || it.name.startsWith("lib/")
            }.forEach { entry ->
                val target = if (entry.name == RESOURCE_TABLE) {
                    storedEntry(entry.name, entry.size, entry.crc, count.bytes)
                } else {
                    ZipEntry(entry.name)
                }
                zip.putNextEntry(target)
                template.getInputStream(entry).use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.writeEntry(MANIFEST, gameManifest)
            zip.writeEntry("assets/_cl_", commandLine)
            for (name in runtimeLibraries) {
                val entry = requireNotNull(player.getEntry(name)) { "Eyo Player 缺少游戏运行库：$name" }
                zip.putNextEntry(ZipEntry(name))
                player.getInputStream(entry).use { it.copyTo(zip) }
                zip.closeEntry()
            }

            val crc = CRC32()
            pack.inputStream().buffered().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var length = input.read(buffer)
                while (length != -1) {
                    crc.update(buffer, 0, length)
                    length = input.read(buffer)
                }
            }
            zip.putNextEntry(storedEntry("assets/$packName", pack.length(), crc.value, count.bytes))
            pack.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    private fun commandLine(vararg args: String): ByteArray {
        val encoded = args.map { it.toByteArray(Charsets.UTF_8) }
        val data = ByteBuffer.allocate(4 + encoded.sumOf { 4 + it.size }).order(ByteOrder.LITTLE_ENDIAN)
        data.putInt(encoded.size)
        encoded.forEach { data.putInt(it.size).put(it) }
        return data.array()
    }

    private fun ZipOutputStream.writeEntry(name: String, data: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(data)
        closeEntry()
    }

    private fun storedEntry(name: String, byteSize: Long, checksum: Long, offset: Long): ZipEntry =
        ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = byteSize
            crc = checksum
            // APK 的未压缩资源表需要四字节对齐，先计入 ZIP 本地文件头及名称。
            val padding = ((4 - (offset + 30 + name.toByteArray(Charsets.UTF_8).size) % 4) % 4).toInt()
            if (padding != 0) {
                extra = ByteBuffer.allocate(4 + padding).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(0xD936.toShort()).putShort(padding.toShort()).array()
            }
        }

    private class ApkOutputStream(private val sink: OutputStream) : OutputStream() {
        var bytes = 0L
            private set

        override fun write(value: Int) {
            sink.write(value)
            bytes++
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            sink.write(buffer, offset, length)
            bytes += length
        }

        override fun close() = sink.close()
    }
}
