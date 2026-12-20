package com.ririv.infinity.displaypane

import android.graphics.Bitmap
import android.util.Size
import kotlin.math.roundToInt

/** Describes the requested output without changing the layout of the source. */
sealed interface DisplayPaneFrameSize {
    data object Original : DisplayPaneFrameSize
    data class FitWithin(val limit: Size) : DisplayPaneFrameSize {
        init { require(limit.width > 0 && limit.height > 0) }
    }

    fun resolve(source: Size): Size {
        require(source.width > 0 && source.height > 0)
        return when (this) {
            Original -> source
            is FitWithin -> {
                val scale = minOf(1.0, limit.width.toDouble() / source.width, limit.height.toDouble() / source.height)
                Size((source.width * scale).roundToInt().coerceAtLeast(1),
                    (source.height * scale).roundToInt().coerceAtLeast(1))
            }
        }
    }
}

/** Transfers ownership of the actual output bitmap and preserves the source aspect ratio. */
data class DisplayPaneFrame(val bitmap: Bitmap, val sourceSize: Size) {
    internal companion object {
        fun takePreview(source: Bitmap, limit: Size): DisplayPaneFrame {
            val sourceSize = Size(source.width, source.height)
            val size = DisplayPaneFrameSize.FitWithin(limit).resolve(sourceSize)
            if (size == sourceSize) return DisplayPaneFrame(source, sourceSize)
            try {
                return DisplayPaneFrame(Bitmap.createScaledBitmap(source, size.width, size.height, true), sourceSize)
            } finally {
                source.recycle()
            }
        }
    }
}
