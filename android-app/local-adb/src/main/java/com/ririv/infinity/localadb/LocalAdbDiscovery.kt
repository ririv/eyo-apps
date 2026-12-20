package com.ririv.infinity.localadb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** 按种类发现当前设备的 ADB 服务；不扫描端口、不接受远端主机。 */
class LocalAdbDiscovery(context: Context) {
    private val manager = context.getSystemService(NsdManager::class.java)
    suspend fun awaitPort(service: LocalAdbService): Int = withContext(Dispatchers.Main.immediate) {
        val result = CompletableDeferred<Int>()
        val callbacks = mutableListOf<NsdManager.ServiceInfoCallback>()
        val resolving = mutableSetOf<String>()
        var discoveryFailed = false
        val mainExecutor = Executor { command -> android.os.Handler(android.os.Looper.getMainLooper()).post(command) }
        fun accept(info: NsdServiceInfo) {
            if (!result.isActive) return
            try {
                val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
                if (info.port in 1..65535 && addresses.any(::isLocalAddress)) result.complete(info.port)
            } catch (error: Exception) {
                result.completeExceptionally(error)
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                discoveryFailed = true
                result.completeExceptionally(IllegalStateException("本机 ADB 服务发现失败：$code"))
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) {
                android.util.Log.e("LocalAdbDiscovery", "停止服务发现失败：$code")
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                mainExecutor.execute { resolve(info) }
            }
            private fun resolve(info: NsdServiceInfo) {
                if (!result.isActive) return
                if (!service.accepts(info.serviceType, info.serviceName) || !resolving.add(info.serviceName)) return
                try {
                    if (Build.VERSION.SDK_INT >= 34) {
                        val callback = object : NsdManager.ServiceInfoCallback {
                            override fun onServiceInfoCallbackRegistrationFailed(code: Int) {
                                callbacks.remove(this)
                                result.completeExceptionally(IllegalStateException("本机 ADB 服务解析失败：$code"))
                            }
                            override fun onServiceUpdated(info: NsdServiceInfo) = accept(info)
                            override fun onServiceLost() = Unit
                            override fun onServiceInfoCallbackUnregistered() = Unit
                        }
                        callbacks += callback
                        manager.registerServiceInfoCallback(info, mainExecutor, callback)
                    } else {
                        // Android 11–13 只提供旧解析接口；没有转用其它发现来源。
                        @Suppress("DEPRECATION")
                        manager.resolveService(info, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                                result.completeExceptionally(IllegalStateException("本机 ADB 服务解析失败：$code"))
                            }
                            override fun onServiceResolved(info: NsdServiceInfo) = accept(info)
                        })
                    }
                } catch (error: Exception) {
                    result.completeExceptionally(error)
                }
            }
        }
        manager.discoverServices(service.type, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            try { withTimeout(10000) { result.await() } }
            catch (_: TimeoutCancellationException) { throw AdbDiscoveryUnavailable(service) }
        } finally {
            result.cancel()
            if (!discoveryFailed) manager.stopServiceDiscovery(listener)
            if (Build.VERSION.SDK_INT >= 34) callbacks.forEach(manager::unregisterServiceInfoCallback)
        }
    }

    private fun isLocalAddress(address: InetAddress): Boolean =
        address.isLoopbackAddress || NetworkInterface.getByInetAddress(address) != null
}
