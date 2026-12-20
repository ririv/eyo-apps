package com.ririv.infinity.displaypane

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.Surface

/**
 * 采集原生视口的一帧画面。
 *
 * SurfaceView 必须从它的真实 Surface 读取，普通 View 则在主线程绘制到位图；
 * 两条路径统一成同一个异步回调，避免上层区分 Browser 和 Wayland。
 */
object NativeSurfaceSnapshotter {
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Draws a View at the requested resolution without allocating a source-sized bitmap. */
    @androidx.annotation.MainThread
    internal fun captureCanvas(view: View, output: DisplayPaneFrameSize): DisplayPaneFrame? {
        if (view.width <= 0 || view.height <= 0) return null
        val source = Size(view.width, view.height)
        val size = output.resolve(source)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            // 只变换绘制目标，不测量或缩放真实 WebView。
            view.draw(Canvas(bitmap).apply {
                scale(size.width.toFloat() / source.width, size.height.toFloat() / source.height)
            })
            return DisplayPaneFrame(bitmap, source)
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    /** 从内容 Surface 取图，不包含 TextureView 的预览缩放与留白。 */
    fun captureSurface(surface: Surface, width: Int, height: Int, callback: (Bitmap?) -> Unit) {
        if (!surface.isValid || width <= 0 || height <= 0) {
            callback(null)
            return
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(surface, bitmap, { result ->
            if (result == PixelCopy.SUCCESS) callback(bitmap)
            else { bitmap.recycle(); callback(null) }
        }, mainHandler)
    }

    fun capture(view: View, callback: (Bitmap?) -> Unit) {
        fun captureOnMain() {
            val width = view.width
            val height = view.height
            if (width <= 0 || height <= 0) {
                callback(null)
                return
            }

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            if (view is SurfaceView) {
                PixelCopy.request(
                    view,
                    bitmap,
                    { result ->
                        if (result == PixelCopy.SUCCESS) {
                            callback(bitmap)
                        } else {
                            bitmap.recycle()
                            callback(null)
                        }
                    },
                    mainHandler,
                )
            } else if (view is TextureView) {
                if (view.isAvailable) callback(view.getBitmap(bitmap))
                else { bitmap.recycle(); callback(null) }
            } else {
                view.draw(Canvas(bitmap))
                callback(bitmap)
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            captureOnMain()
        } else {
            // 已收起的浏览器仍能绘制，但此时 View.post 要等它再次附着才执行。
            mainHandler.post(::captureOnMain)
        }
    }
}
