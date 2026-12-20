package com.ririv.infinity.displaypane

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Size
import android.webkit.WebView
import com.ririv.infinity.browserdriver.BrowserSessionId

class RetainedBrowserTestApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // 目录属于进程；同一 PID 中重新绑定 Service 时不能再次配置。
        if (Build.VERSION.SDK_INT >= 28 && getProcessName() == "${base.packageName}:browser_test") {
            WebView.setDataDirectorySuffix("browser-test")
        }
    }
}

class RetainedBrowserTestService : Service() {
    private lateinit var pages: BrowserProcessPages
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { message ->
        val id = requireNotNull(message.data.getString("session"))
        @Suppress("DEPRECATION")
        val socket = requireNotNull(message.data.getParcelable<ParcelFileDescriptor>("endpoint"))
        if (message.data.getBoolean("exitBeforeHello")) Process.killProcess(Process.myPid())
        else pages.open(BrowserSessionId(id), Size(480, 640), socket)
        true
    })

    override fun onCreate() {
        super.onCreate()
        pages = BrowserProcessPages(this)
    }

    override fun onBind(intent: Intent): IBinder = endpoint.binder

    override fun onDestroy() {
        pages.close()
        super.onDestroy()
    }
}
