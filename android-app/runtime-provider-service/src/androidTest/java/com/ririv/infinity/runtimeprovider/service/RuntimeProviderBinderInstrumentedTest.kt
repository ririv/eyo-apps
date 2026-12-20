package com.ririv.infinity.runtimeprovider.service

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.FileInputStream
import java.io.FileOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeProviderBinderInstrumentedTest {
    @Test
    fun authorizedChannelIsBidirectionalAndOpaque() {
        lateinit var providerEndpoint: ParcelFileDescriptor
        val binder = RuntimeProviderBinder(
            authorizer = RuntimeProviderAuthorizer { RuntimeProviderAuthorization.Allowed },
            streamAcceptor = RuntimeProviderStreamAcceptor { _, endpoint ->
                providerEndpoint = endpoint
            },
        )

        val clientEndpoint = binder.openChannel()
        try {
            val request = byteArrayOf(0, 1, 2, 10, 13, 127, -1)
            FileOutputStream(clientEndpoint.fileDescriptor).write(request)
            assertArrayEquals(
                request,
                FileInputStream(providerEndpoint.fileDescriptor).readExactly(request.size),
            )

            val response = "{\"jsonrpc\":\"2.0\"}\n".encodeToByteArray()
            FileOutputStream(providerEndpoint.fileDescriptor).write(response)
            assertArrayEquals(
                response,
                FileInputStream(clientEndpoint.fileDescriptor).readExactly(response.size),
            )
        } finally {
            clientEndpoint.close()
            providerEndpoint.close()
        }
    }

    @Test
    fun deniedCallerCannotCreateChannel() {
        var accepted = false
        val binder = RuntimeProviderBinder(
            authorizer = RuntimeProviderAuthorizer {
                RuntimeProviderAuthorization.Denied("未授权")
            },
            streamAcceptor = RuntimeProviderStreamAcceptor { _, endpoint ->
                accepted = true
                endpoint.close()
            },
        )

        try {
            binder.openChannel()
            fail("未授权调用必须被拒绝")
        } catch (_: SecurityException) {
            assertFalse(accepted)
        }
    }

    private fun FileInputStream.readExactly(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = read(bytes, offset, size - offset)
            check(count >= 0) { "通道在读取完整消息前关闭" }
            offset += count
        }
        return bytes
    }
}
