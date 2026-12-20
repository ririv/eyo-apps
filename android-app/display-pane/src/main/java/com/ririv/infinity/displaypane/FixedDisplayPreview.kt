package com.ririv.infinity.displaypane

import android.content.Context
import android.util.Size
import android.view.TextureView
import android.widget.FrameLayout
import com.ririv.infinity.virtualdisplay.DisplayContentLayout

/** Keeps a retained texture at the display buffer size while fitting it into the view. */
internal open class FixedDisplayPreview(context: Context, canvas: Size) : FrameLayout(context) {
    val texture = TextureView(context)
    var canvasSize = canvas
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    init { addView(texture) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(canvasSize.width, widthMeasureSpec), resolveSize(canvasSize.height, heightMeasureSpec))
        // TextureView 每次创建绘制层都会把自己的尺寸写回缓冲区，不把小窗尺寸交给它。
        texture.measure(MeasureSpec.makeMeasureSpec(canvasSize.width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(canvasSize.height, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val canvasWidth = texture.measuredWidth
        val canvasHeight = texture.measuredHeight
        texture.layout(0, 0, canvasWidth, canvasHeight)
        if (width <= 0 || height <= 0) return
        // 只缩放 View 的呈现，留白和触摸坐标共用同一个映射。
        val fit = DisplayContentLayout(canvasWidth, canvasHeight, width, height)
        texture.pivotX = 0f
        texture.pivotY = 0f
        texture.scaleX = fit.scale
        texture.scaleY = fit.scale
        texture.translationX = fit.left
        texture.translationY = fit.top
    }
}
