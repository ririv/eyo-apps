package com.ririv.infinity.virtualdisplay

import kotlin.math.min

/** 内容画布与预览容器的等比映射；留白不属于可点击的应用内容。 */
data class DisplayContentLayout(
    val contentWidth: Int,
    val contentHeight: Int,
    val viewWidth: Int,
    val viewHeight: Int,
) {
    init {
        require(contentWidth > 0 && contentHeight > 0 && viewWidth > 0 && viewHeight > 0)
    }

    val scale: Float = min(viewWidth.toFloat() / contentWidth, viewHeight.toFloat() / contentHeight)
    val width: Float = contentWidth * scale
    val height: Float = contentHeight * scale
    val left: Float = (viewWidth - width) / 2f
    val top: Float = (viewHeight - height) / 2f

    fun previewPoint(x: Float, y: Float): DisplayPreviewPoint =
        DisplayPreviewPoint(left + x * width, top + y * height)

    fun contentPoint(x: Float, y: Float): AndroidDisplayPoint? {
        if (!x.isFinite() || !y.isFinite() || x < left || x > left + width || y < top || y > top + height) return null
        return AndroidDisplayPoint(
            ((x - left) / width).coerceIn(0f, 1f),
            ((y - top) / height).coerceIn(0f, 1f),
        )
    }
}

data class DisplayPreviewPoint(val x: Float, val y: Float)
