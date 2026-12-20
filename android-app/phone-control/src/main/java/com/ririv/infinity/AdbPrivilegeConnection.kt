package com.ririv.infinity

import android.content.Context
import com.ririv.infinity.androidprivilege.DisplayPrivilegeRendezvous
import com.ririv.infinity.androidprivilege.IDisplayPrivilegeService
import com.ririv.infinity.localadb.LocalAdbProcess
import com.ririv.infinity.localadb.LocalAdbSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 主屏能力持有自己的受限 Binder 租约，不依赖先创建一个虚拟副屏。 */
internal class AdbPrivilegeConnection private constructor(val service: IDisplayPrivilegeService,
    private val process: LocalAdbProcess,
    private val link: LocalAdbSession.ConnectionId,
) : AutoCloseable {
    fun isCurrent(current: LocalAdbSession.ConnectionId?): Boolean =
        link === current && service.asBinder().isBinderAlive

    override fun close() = process.close()
    companion object {
        suspend fun open(context: Context, adb: LocalAdbSession, link: LocalAdbSession.ConnectionId): AdbPrivilegeConnection = withContext(Dispatchers.IO) {
            val ticket = DisplayPrivilegeRendezvous.register()
            val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
            val process = try {
                adb.openProcess("CLASSPATH='$apk' app_process / --nice-name=infinity-phone-control com.ririv.infinity.androidprivilege.DisplayPrivilegeServer ${context.applicationInfo.uid} ${context.packageName}.display-privilege $ticket")
            } catch (error: Exception) { DisplayPrivilegeRendezvous.cancel(ticket); throw error }
            try { AdbPrivilegeConnection(DisplayPrivilegeRendezvous.await(ticket), process, link) }
            catch (error: Exception) { process.close(); throw error }
        }
    }
}
