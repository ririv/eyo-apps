package com.ririv.infinity.browser

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Size
import com.ririv.infinity.displaypane.DisplayPaneFrame
import com.ririv.infinity.displaypane.DisplayPaneFrameSize
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

/** Private pipe protocol for browser frames; the recipient allocates only the requested size. */
internal object BrowserHostFrameWire {
    fun Bundle.putFrameSize(size: DisplayPaneFrameSize) = when (size) {
        DisplayPaneFrameSize.Original -> putString("frameSize", "original")
        is DisplayPaneFrameSize.FitWithin -> {
            putString("frameSize", "preview")
            putInt("maxWidth", size.limit.width)
            putInt("maxHeight", size.limit.height)
        }
    }

    fun Bundle.getFrameSize(): DisplayPaneFrameSize = when (getString("frameSize")) {
        "original" -> DisplayPaneFrameSize.Original
        "preview" -> DisplayPaneFrameSize.FitWithin(Size(getInt("maxWidth"), getInt("maxHeight")))
        else -> error("未知浏览器画面尺寸")
    }

    fun write(output: DataOutputStream, frame: DisplayPaneFrame) {
        val bitmap = frame.bitmap
        output.writeInt(frame.sourceSize.width)
        output.writeInt(frame.sourceSize.height)
        transfer(bitmap.width, bitmap.height) { y, rows, pixels, bytes, buffer, count ->
            bitmap.getPixels(pixels, 0, bitmap.width, 0, y, bitmap.width, rows)
            buffer.rewind()
            buffer.put(pixels, 0, count)
            output.write(bytes, 0, count * Int.SIZE_BYTES)
        }
    }

    fun read(input: DataInputStream, requested: DisplayPaneFrameSize): DisplayPaneFrame {
        val source = Size(input.readInt(), input.readInt())
        val size = requested.resolve(source)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            transfer(size.width, size.height) { y, rows, pixels, bytes, buffer, count ->
                input.readFully(bytes, 0, count * Int.SIZE_BYTES)
                buffer.rewind()
                buffer.get(pixels, 0, count)
                bitmap.setPixels(pixels, 0, size.width, 0, y, size.width, rows)
            }
            return DisplayPaneFrame(bitmap, source)
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    // 按行分块，不为原尺寸截图再分配一份整图大小的中间缓冲。
    private inline fun transfer(width: Int, height: Int,
        block: (Int, Int, IntArray, ByteArray, java.nio.IntBuffer, Int) -> Unit) {
        val rows = minOf(height, maxOf(1, 16_384 / width))
        val pixels = IntArray(width * rows)
        val bytes = ByteArray(pixels.size * Int.SIZE_BYTES)
        val buffer = ByteBuffer.wrap(bytes).asIntBuffer()
        for (y in 0 until height step rows) {
            val count = minOf(rows, height - y)
            block(y, count, pixels, bytes, buffer, count * width)
        }
    }
}
