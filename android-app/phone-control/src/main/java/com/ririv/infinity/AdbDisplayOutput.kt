package com.ririv.infinity

import android.content.Context
import android.view.Surface
import com.ririv.infinity.androidprivilege.DisplayPrivilegeRendezvous
import com.ririv.infinity.androidprivilege.RemoteDisplayOutput
import com.ririv.infinity.androidprivilege.IDisplayPrivilegeService
import com.ririv.infinity.localadb.LocalAdbSession
import com.ririv.infinity.virtualdisplay.AndroidDisplayOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 将已有本机 ADB 授权桥接到 APK 内受限 Binder 显示接口。 */
internal object AdbDisplayOutput {
    suspend fun create(context: Context, adb: LocalAdbSession, surface: Surface, width: Int, height: Int,
        density: Int, refreshRate: Float, onReady: (IDisplayPrivilegeService) -> Unit,
        onClosed: (IDisplayPrivilegeService) -> Unit,
    ): AndroidDisplayOutput = withContext(Dispatchers.IO) {
        val ticket = DisplayPrivilegeRendezvous.register()
        val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
        val process = try {
            adb.openProcess("CLASSPATH='$apk' app_process / --nice-name=infinity-display-privilege com.ririv.infinity.androidprivilege.DisplayPrivilegeServer ${context.applicationInfo.uid} ${context.packageName}.display-privilege $ticket")
        } catch (error: Exception) { DisplayPrivilegeRendezvous.cancel(ticket); throw error }
        try {
            val service = DisplayPrivilegeRendezvous.await(ticket)
            RemoteDisplayOutput.create(service, surface, width, height, density, refreshRate) {
                onClosed(service)
                process.close()
            }.also { onReady(service) }
        } catch (error: Exception) { process.close(); throw error }
    }
}
