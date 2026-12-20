package com.ririv.infinity.runtimeprovider.service

import android.os.Binder
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ririv.infinity.runtimeprovider.androidipc.IWaylandClientChannelSource
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeProviderWaylandBinderInstrumentedTest {
    @Test
    fun registeredSourceReceivesExplicitThreadId() {
        val registry = RuntimeProviderWaylandClientRegistry()
        val binder = RuntimeProviderWaylandBinder(
            authorizer = RuntimeProviderAuthorizer { RuntimeProviderAuthorization.Allowed },
            registry = registry,
        )
        var receivedThreadId: String? = null
        lateinit var clientEndpoint: ParcelFileDescriptor
        val source = object : IWaylandClientChannelSource.Stub() {
            override fun openClientChannel(threadId: String): ParcelFileDescriptor {
                receivedThreadId = threadId
                val endpoints = ParcelFileDescriptor.createReliableSocketPair()
                clientEndpoint = endpoints[1]
                return endpoints[0]
            }
        }

        binder.attachClientChannelSource(source)
        val providerEndpoint = registry.openClientChannel(
            RuntimeProviderCaller(Binder.getCallingUid()),
            "thread-1",
        )
        try {
            assertEquals("thread-1", receivedThreadId)
        } finally {
            providerEndpoint.close()
            clientEndpoint.close()
            registry.close()
        }
    }

    @Test
    fun detachedSourceCannotOpenChannel() {
        val registry = RuntimeProviderWaylandClientRegistry()
        val binder = RuntimeProviderWaylandBinder(
            authorizer = RuntimeProviderAuthorizer { RuntimeProviderAuthorization.Allowed },
            registry = registry,
        )
        val source = object : IWaylandClientChannelSource.Stub() {
            override fun openClientChannel(threadId: String): ParcelFileDescriptor =
                error("不应调用")
        }

        binder.attachClientChannelSource(source)
        binder.detachClientChannelSource(source)

        try {
            registry.openClientChannel(
                RuntimeProviderCaller(Binder.getCallingUid()),
                "thread-1",
            )
            fail("注销后不能再打开 Wayland 通道")
        } catch (_: IllegalStateException) {
            Unit
        } finally {
            registry.close()
        }
    }

    @Test
    fun sourceIsIsolatedByCallerUid() {
        val registry = RuntimeProviderWaylandClientRegistry()
        val owner = RuntimeProviderCaller(1001)
        val other = RuntimeProviderCaller(1002)
        val source = object : IWaylandClientChannelSource.Stub() {
            override fun openClientChannel(threadId: String): ParcelFileDescriptor =
                error("其它 UID 不应访问此通道源")
        }
        registry.attach(owner, source)

        try {
            registry.openClientChannel(other, "thread-1")
            fail("其它 UID 不能复用已注册的 Wayland 通道源")
        } catch (_: IllegalStateException) {
            Unit
        } finally {
            registry.close()
        }
    }

    @Test
    fun blankThreadIdIsRejectedBeforeCallingSource() {
        val registry = RuntimeProviderWaylandClientRegistry()
        val caller = RuntimeProviderCaller(1001)
        val source = object : IWaylandClientChannelSource.Stub() {
            override fun openClientChannel(threadId: String): ParcelFileDescriptor =
                error("空 threadId 不应下发给通道源")
        }
        registry.attach(caller, source)

        try {
            registry.openClientChannel(caller, " ")
            fail("空 threadId 必须被拒绝")
        } catch (_: IllegalArgumentException) {
            Unit
        } finally {
            registry.close()
        }
    }
}
