package com.ririv.infinity.androidprivilege

import com.ririv.infinity.virtualdisplay.AndroidControlFailure

import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Display
import java.io.ByteArrayOutputStream

/** 主屏几何与副屏身份分开建模，不能通过放宽副屏 ID 校验取得主屏权限。 */
data class PrimaryScreenGeometry(val width: Int, val height: Int, val rotation: Int) {
    init { require(width > 0 && height > 0 && rotation in 0..3) }
    fun requireCurrent() {
        PrimaryScreen.requireUnlocked()
        requireCurrent(PrimaryScreen.geometry())
    }
    fun requireCurrent(actual: PrimaryScreenGeometry) {
        if (this != actual) throw AndroidControlFailure(
            AndroidControlFailure.Reason.SCREENSHOT_REQUIRED, "手机主屏尺寸或方向已变化，请重新截图",
        )
    }
}

/** 只在用户授权的 shell/root 服务中调用平台截图接口，不执行 screencap 命令。 */
internal object PrimaryScreen {
    fun requireUnlocked() {
        val service = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)
        check(Class.forName("android.view.IWindowManager").getMethod("isKeyguardLocked").invoke(service) == false) { "手机处于锁屏状态，不能操作主屏" }
    }
    private fun display(): Display {
        val type = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val manager = type.getMethod("getInstance").invoke(null)
        return type.getMethod("getRealDisplay", Int::class.javaPrimitiveType)
            .invoke(manager, Display.DEFAULT_DISPLAY) as? Display ?: error("手机主屏不可用")
    }

    fun geometry(): PrimaryScreenGeometry {
        val display = display()
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") display.getRealMetrics(metrics)
        return PrimaryScreenGeometry(metrics.widthPixels, metrics.heightPixels, display.rotation)
    }

    fun capture(): Bundle {
        val before = geometry()
        val bitmap = if (Build.VERSION.SDK_INT >= 34) {
            // AOSP IWindowManager.captureDisplay 使用逻辑显示器，保留当前旋转，不猜测物理屏 ID。
            val capture = Class.forName("android.window.ScreenCapture")
            val listener = capture.getMethod("createSyncCaptureListener").invoke(null)
            val window = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)
            Class.forName("android.view.IWindowManager").getMethod("captureDisplay", Int::class.javaPrimitiveType,
                Class.forName("android.window.ScreenCapture\$CaptureArgs"),
                Class.forName("android.window.ScreenCapture\$ScreenCaptureListener"))
                .invoke(window, Display.DEFAULT_DISPLAY, null, listener)
            val buffer = Class.forName("android.window.ScreenCapture\$SynchronousScreenCaptureListener")
                .getMethod("getBuffer").invoke(listener) ?: error("系统未返回主屏截图")
            bitmap(buffer)
        } else if (Build.VERSION.SDK_INT >= 31) {
            val surface = Class.forName("android.view.SurfaceControl")
            val token = surface.getMethod("getInternalDisplayToken").invoke(null) ?: error("主屏显示令牌不可用")
            val builder = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs\$Builder")
                .getConstructor(android.os.IBinder::class.java).newInstance(token)
            val args = builder.javaClass.getMethod("build").invoke(builder)
            val buffer = surface.getMethod("captureDisplay", args.javaClass).invoke(null, args)
                ?: error("系统未返回主屏截图")
            bitmap(buffer)
        } else {
            check(Build.VERSION.SDK_INT >= 30) { "手机主屏控制需要 Android 11 或更高版本" }
            Class.forName("android.view.SurfaceControl").getMethod("screenshot", android.graphics.Rect::class.java,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(null, android.graphics.Rect(), before.width, before.height, before.rotation) as? Bitmap
                ?: error("系统未返回主屏截图")
        }
        val bytes = try {
            before.requireCurrent()
            check(bitmap.width == before.width && bitmap.height == before.height) { "主屏截图方向与显示器不一致，拒绝返回错误坐标" }
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)) { "主屏截图编码失败" }
                output.toByteArray().also { check(it.size <= 8 * 1024 * 1024) { "主屏截图超过大小限制" } }
            }
        } finally { bitmap.recycle() }
        val pipe = ParcelFileDescriptor.createReliablePipe()
        Thread({
            try { ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(bytes) } }
            catch (error: Exception) { android.util.Log.e("PrimaryScreen", "主屏截图传输失败", error) }
        }, "primary-screen-image").start()
        return Bundle().apply {
            putInt("width", before.width); putInt("height", before.height); putInt("rotation", before.rotation)
            putInt("imageBytes", bytes.size)
            putParcelable("image", pipe[0])
        }
    }

    private fun bitmap(buffer: Any): Bitmap {
        val hardware = buffer.javaClass.getMethod("getHardwareBuffer").invoke(buffer) as android.hardware.HardwareBuffer
        return try { buffer.javaClass.getMethod("asBitmap").invoke(buffer) as? Bitmap ?: error("主屏截图无法读取") }
        finally { hardware.close() }
    }
}
