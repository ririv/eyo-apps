package com.ririv.infinity.godotapkexport

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Rewrites the application ID and display name in the compiled game template manifest. */
internal object GodotGameManifest {
    private const val TEMPLATE_ID = "com.ririv.godot.generated.template"
    private const val TEMPLATE_LABEL = "INFINITY_GODOT_GAME_LABEL"
    private const val UTF8_FLAG = 0x100
    private const val SORTED_FLAG = 1

    fun forGame(manifest: ByteArray, applicationId: String, label: String): ByteArray {
        val source = ByteBuffer.wrap(manifest).order(ByteOrder.LITTLE_ENDIAN)
        require(source.getShort(0).toInt() == 3 && source.getInt(4) == manifest.size) { "游戏模板 Manifest 格式无效" }
        val pool = source.getShort(2).toInt()
        require(source.getShort(pool).toInt() == 1) { "游戏模板 Manifest 缺少字符串池" }
        val poolHeaderSize = source.getShort(pool + 2).toInt()
        val poolSize = source.getInt(pool + 4)
        val count = source.getInt(pool + 8)
        val styleCount = source.getInt(pool + 12)
        val flags = source.getInt(pool + 16)
        val stringsAt = source.getInt(pool + 20)
        require(styleCount == 0 && stringsAt == poolHeaderSize + count * 4) { "游戏模板 Manifest 字符串池格式无效" }
        val utf8 = flags and UTF8_FLAG != 0

        val strings = ByteArrayOutputStream()
        val offsets = IntArray(count)
        var foundId = false
        var foundLabel = false
        for (index in 0 until count) {
            source.position(pool + stringsAt + source.getInt(pool + poolHeaderSize + index * 4))
            val original = readString(source, utf8)
            if (original == TEMPLATE_ID) foundId = true
            if (original == TEMPLATE_LABEL) foundLabel = true
            val value = when {
                original == TEMPLATE_LABEL -> label
                original == TEMPLATE_ID || original.startsWith("$TEMPLATE_ID.") -> applicationId + original.removePrefix(TEMPLATE_ID)
                else -> original
            }
            offsets[index] = strings.size()
            writeString(strings, value, utf8)
        }
        check(foundId && foundLabel) { "游戏模板 Manifest 缺少占位包名或名称" }
        while (strings.size() % 4 != 0) strings.write(0)

        val newPoolSize = stringsAt + strings.size()
        val result = ByteBuffer.allocate(manifest.size - poolSize + newPoolSize).order(ByteOrder.LITTLE_ENDIAN)
        result.put(manifest, 0, pool + poolHeaderSize)
        result.putInt(4, result.capacity())
        result.putInt(pool + 4, newPoolSize)
        result.putInt(pool + 16, flags and SORTED_FLAG.inv())
        offsets.forEach { result.putInt(it) }
        result.put(strings.toByteArray())
        result.put(manifest, pool + poolSize, manifest.size - pool - poolSize)
        return result.array()
    }

    private fun readString(source: ByteBuffer, utf8: Boolean): String {
        val length = if (utf8) {
            readUtf8Length(source)
            readUtf8Length(source)
        } else {
            val first = source.short.toInt() and 0xffff
            require(first and 0x8000 == 0) { "游戏模板 Manifest 字符串过长" }
            first * 2
        }
        val bytes = ByteArray(length)
        source.get(bytes)
        return bytes.toString(if (utf8) Charsets.UTF_8 else Charsets.UTF_16LE)
    }

    private fun readUtf8Length(source: ByteBuffer): Int {
        val first = source.get().toInt() and 0xff
        return if (first < 128) first else ((first and 0x7f) shl 8) or (source.get().toInt() and 0xff)
    }

    private fun writeString(output: ByteArrayOutputStream, value: String, utf8: Boolean) {
        val bytes = value.toByteArray(if (utf8) Charsets.UTF_8 else Charsets.UTF_16LE)
        if (utf8) {
            writeUtf8Length(output, value.length)
            writeUtf8Length(output, bytes.size)
            output.write(bytes)
            output.write(0)
        } else {
            require(value.length < 0x8000) { "游戏名称过长" }
            output.write(value.length and 0xff)
            output.write(value.length ushr 8)
            output.write(bytes)
            output.write(0)
            output.write(0)
        }
    }

    private fun writeUtf8Length(output: ByteArrayOutputStream, length: Int) {
        require(length < 0x8000) { "游戏名称过长" }
        if (length >= 128) output.write((length ushr 8) or 0x80)
        output.write(length and 0xff)
    }
}
