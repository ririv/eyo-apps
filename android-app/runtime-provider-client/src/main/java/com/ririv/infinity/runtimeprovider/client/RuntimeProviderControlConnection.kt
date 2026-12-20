package com.ririv.infinity.runtimeprovider.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.runtimeprovider.androidipc.IRuntimeProviderControl
import com.ririv.infinity.runtimeprovider.androidipc.RUNTIME_PROVIDER_CONTROL_SERVICE_ACTION
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CompletableDeferred

/** 打开 Android Provider 的独立控制通道，并把 Binder 生命周期交给控制会话。 */
internal class RuntimeProviderControlConnection(
    context: Context,
    private val component: ComponentName,
) {
    private val applicationContext = context.applicationContext

    suspend fun openSession(): RuntimeProviderControlSession {
        val endpoint = CompletableDeferred<ParcelFileDescriptor>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                try {
                    endpoint.complete(
                        requireNotNull(
                            IRuntimeProviderControl.Stub.asInterface(binder).openControlChannel(),
                        ) { "Runtime Provider 返回了空控制通道" },
                    )
                } catch (error: Throwable) {
                    endpoint.completeExceptionally(error)
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                endpoint.completeExceptionally(
                    IllegalStateException("Runtime Provider 控制服务已断开：${name.flattenToShortString()}"),
                )
            }

            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
            override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
        }
        val bound = applicationContext.bindService(
            Intent(RUNTIME_PROVIDER_CONTROL_SERVICE_ACTION).setComponent(component),
            connection,
            Context.BIND_AUTO_CREATE,
        )
        check(bound) { "无法绑定 Runtime Provider 控制服务：${component.flattenToShortString()}" }
        val descriptor = try {
            endpoint.await()
        } catch (error: Throwable) {
            applicationContext.unbindService(connection)
            throw error
        }
        return RuntimeProviderControlSession(
            object : RuntimeProviderTransport {
                override val input = FileInputStream(descriptor.fileDescriptor)
                override val output = FileOutputStream(descriptor.fileDescriptor)

                override fun close() {
                    runCatching { descriptor.close() }
                    runCatching { applicationContext.unbindService(connection) }
                }
            },
        )
    }
}
