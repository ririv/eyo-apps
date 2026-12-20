package com.ririv.infinity.browser

/** Maps a fixed page canvas into the available Android window without changing its layout. */
internal data class BrowserPageFit(val scale: Float, val x: Float, val y: Float) {
    companion object {
        fun calculate(canvasWidth: Int, canvasHeight: Int, frameWidth: Int, frameHeight: Int): BrowserPageFit {
            val scale = minOf(frameWidth.toFloat() / canvasWidth, frameHeight.toFloat() / canvasHeight)
            return BrowserPageFit(scale, (frameWidth - canvasWidth * scale) / 2f, (frameHeight - canvasHeight * scale) / 2f)
        }
    }
}
