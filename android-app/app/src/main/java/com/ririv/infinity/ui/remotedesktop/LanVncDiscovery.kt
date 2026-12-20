package com.ririv.infinity.ui.remotedesktop

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ext.SdkExtensions
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.suspendCancellableCoroutine

/** Browses only desktop services explicitly advertised on the local network. */
internal class LanVncDiscovery(context: Context) {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val application = context.applicationContext
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)

    data class Address(val host: String, val port: Int)

    fun browse() = callbackFlow {
        val services = mutableMapOf<String, NsdServiceInfo>()
        val lock = if (Build.VERSION.SDK_INT < 33 || SdkExtensions.getExtensionVersion(33) < 7) {
            wifi.createMulticastLock("infinity-remote-desktop")
        } else null
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = publish()
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                close(IllegalStateException("DNS-SD browse: $code"))
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) {
                android.util.Log.w("LanVncDiscovery", "停止 DNS-SD 浏览失败：$code")
            }
            override fun onServiceFound(info: NsdServiceInfo) {
                services[info.serviceName] = info
                publish()
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                services.remove(info.serviceName)
                publish()
            }
            private fun publish() {
                trySend(services.values.sortedBy { it.serviceName })
            }
        }
        try {
            lock?.acquire()
            manager.discoverServices("_rfb._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            awaitClose {
                try { manager.stopServiceDiscovery(listener) }
                catch (_: IllegalArgumentException) { /* 启动失败后，系统已经移除注册。 */ }
            }
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }.conflate()

    @Suppress("DEPRECATION")
    suspend fun resolve(service: NsdServiceInfo): Address = suspendCancellableCoroutine { result ->
        fun accept(info: NsdServiceInfo) {
            val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
            val host = (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress
            if (host != null && info.port in 1..65535) result.resume(Address(host, info.port))
            else result.resumeWithException(IllegalStateException("DNS-SD address unavailable"))
        }
        fun fail(code: Int) {
            if (result.isActive) result.resumeWithException(IllegalStateException("DNS-SD resolve: $code"))
        }

        // 单次解析取得用户选中的服务地址；持续浏览由 browse 的监听器管理。
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) = fail(code)
            override fun onServiceResolved(info: NsdServiceInfo) {
                if (result.isActive) accept(info)
            }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            manager.resolveService(service, application.mainExecutor, listener)
            result.invokeOnCancellation {
                try { manager.stopServiceResolution(listener) }
                catch (_: IllegalArgumentException) { /* 解析已经结束。 */ }
            }
        } else manager.resolveService(service, listener)
    }
}
