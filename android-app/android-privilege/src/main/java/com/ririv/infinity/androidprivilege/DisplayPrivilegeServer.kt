package com.ririv.infinity.androidprivilege

import android.content.Context
import android.os.Bundle
import android.os.Process
import kotlin.system.exitProcess

/** 由用户授权的 ADB 启动 APK 内 Binder 服务；stdin 关闭即结束，不监听公开 socket。 */
object DisplayPrivilegeServer {
    @JvmStatic fun main(args: Array<String>) {
        try {
            check(Process.myUid() in setOf(0, 2000))
            require(args.size == 3)
            @Suppress("DEPRECATION") android.os.Looper.prepareMainLooper()
            val activityThread = Class.forName("android.app.ActivityThread")
            val thread = activityThread.getMethod("systemMain").invoke(null)
            val system = activityThread.getMethod("getSystemContext").invoke(thread) as Context
            val context = system.createPackageContext("com.android.shell", 0)
            val ownerUid = args[0].toInt()
            val authority = args[1]
            val provider = context.packageManager.resolveContentProvider(authority, 0)
                ?: error("显示服务交接入口不存在")
            check(provider.applicationInfo.uid == ownerUid) { "显示服务宿主身份不匹配" }
            val service = DisplayUserService(context, ownerUid)
            // app_process 的系统 ContextResolver 使用 android 包名，不能冒充 uid 2000；
            // 通过 shell 的外部 Provider 接口传递自己的 AttributionSource。
            val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
            val token = android.os.Binder()
            val userId = ownerUid / 100000
            val holder = am.javaClass.getMethod("getContentProviderExternal", String::class.java,
                Int::class.javaPrimitiveType, android.os.IBinder::class.java, String::class.java)
                .invoke(am, authority, userId, token, "infinity-display") ?: error("无法连接显示服务交接入口")
            try {
                val remote = holder.javaClass.getField("provider").get(holder)
                val extras = Bundle().apply { putBinder("service", service) }
                val ipc = Class.forName("android.content.IContentProvider")
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    val source = android.content.AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
                    ipc.getMethod("call", android.content.AttributionSource::class.java, String::class.java,
                        String::class.java, String::class.java, Bundle::class.java)
                        .invoke(remote, source, authority, "attach", args[2], extras)
                } else {
                    ipc.getMethod("call", String::class.java, String::class.java, String::class.java,
                        String::class.java, String::class.java, Bundle::class.java)
                        .invoke(remote, "com.android.shell", null, authority, "attach", args[2], extras)
                }
            } finally {
                am.javaClass.getMethod("removeContentProviderExternalAsUser", String::class.java,
                    android.os.IBinder::class.java, Int::class.javaPrimitiveType).invoke(am, authority, token, userId)
            }
            Thread({
                try { while (System.`in`.read() != -1) { /* 只持有生命周期，不接受自由命令。 */ } }
                finally { exitProcess(0) }
            }, "display-connection-lifetime").start()
            android.os.Looper.loop()
        } catch (error: Exception) {
            android.util.Log.e("InfinityDisplayPrivilege", "显示服务启动失败", error)
            exitProcess(1)
        }
    }
}
