package com.ririv.infinity.browser

import android.app.Dialog
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.view.ContextThemeWrapper
import android.view.WindowManager

/** Links browser windows to the real chat window without sharing a View or starting another Activity. */
internal data class BrowserWindowParent(val activity: IBinder, val displayId: Int) {
    fun context(service: Context): Context {
        val display = checkNotNull(service.getSystemService(DisplayManager::class.java).getDisplay(displayId))
        val displayContext = service.createDisplayContext(display)
        val base = if (Build.VERSION.SDK_INT >= 30)
            displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION, null)
        else displayContext
        return ContextThemeWrapper(base, android.R.style.Theme_Material_Light_NoActionBar)
    }

    fun pageContext(context: Context): Context {
        // Chromium 用这个 Context 创建普通 Dialog。借 Activity 令牌，不借聊天 View，也不伪造系统弹窗。
        val owner = checkNotNull(Dialog(context).window)
        owner.setWindowManager(context.getSystemService(WindowManager::class.java), activity, "InfinityBrowser", true)
        return object : ContextThemeWrapper(context, 0) {
            override fun getSystemService(name: String): Any? =
                if (name == WINDOW_SERVICE) owner.windowManager else super.getSystemService(name)
        }
    }
}
