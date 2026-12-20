package com.ririv.infinity.androidprivilege

import android.view.Display
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo

/** 只允许 Infinity 拥有的非主屏；启动和输入共享这份目标校验。 */
internal class OwnedAndroidDisplay(private val ownerUid: Int) {
    private val displays = Class.forName("android.hardware.display.DisplayManagerGlobal").let {
        it.getMethod("getInstance").invoke(null)
    }
    fun info(displayId: Int): AndroidDisplayInfo {
        require(displayId > 0) { "不能操作手机主屏" }
        val display = displays.javaClass.getMethod("getRealDisplay", Int::class.javaPrimitiveType)
            .invoke(displays, displayId) as? Display ?: error("Android 副屏已不存在")
        val actualOwner = Display::class.java.getMethod("getOwnerUid").invoke(display)
        check(actualOwner == ownerUid || (actualOwner == android.os.Process.myUid() &&
            display.name == "InfinityAndroidApps:$ownerUid")) { "不能操作其它应用的显示器" }
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") display.getRealMetrics(metrics)
        return AndroidDisplayInfo(displayId, metrics.widthPixels, metrics.heightPixels)
    }
}
