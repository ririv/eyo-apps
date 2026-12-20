package com.ririv.infinity.virtualdisplay

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Bundle
import android.view.View
import android.view.ViewGroup

/**
 * 管理用于后台渲染的虚拟显示器生命周期。
 */
class VirtualDisplayManager(
    private val context: Context,
) {
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var imageReader: ImageReader? = null

    fun createVirtualDisplay(width: Int, height: Int, density: Int): Int {
        virtualDisplay?.let {
            return it.display.displayId
        }

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY

        val display = displayManager.createVirtualDisplay(
            "InfinityVirtualDisplay",
            width,
            height,
            density,
            reader.surface,
            flags,
        )
        virtualDisplay = display

        return display.display.displayId
    }

    fun hostView(displayId: Int, view: View) {
        val display = displayManager.getDisplay(displayId) ?: error("未找到虚拟显示器：displayId=$displayId")

        presentation?.dismiss()
        (view.parent as? ViewGroup)?.removeView(view)

        val session = object : Presentation(context, display) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                window?.setBackgroundDrawable(ColorDrawable(0xFFFFFFFF.toInt()))
                setContentView(view)
            }
        }

        session.show()
        presentation = session
    }

    fun release() {
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
    }

    fun getDisplayId(): Int? {
        return virtualDisplay?.display?.displayId
    }
}
