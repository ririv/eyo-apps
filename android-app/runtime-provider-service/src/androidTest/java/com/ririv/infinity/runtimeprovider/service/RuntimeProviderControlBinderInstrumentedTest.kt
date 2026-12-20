package com.ririv.infinity.runtimeprovider.service

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderWireCodec
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeProviderControlBinderInstrumentedTest {
    @Test(timeout = 10_000)
    fun closingAChannelDuringARequestKeepsTheHostAvailable() {
        val requestStarted = CountDownLatch(1)
        val completeRequest = CountDownLatch(1)
        val writeFailed = CountDownLatch(1)
        RuntimeProviderControlHost(
            handler = { _, request ->
                if (request.id == 9L) {
                    requestStarted.countDown()
                    check(completeRequest.await(3, SECONDS))
                }
                RuntimeProviderCallResult.Success("{}")
            },
            errorSink = { message ->
                if ("控制响应写入失败" in message) writeFailed.countDown()
            },
        ).use { host ->
            val binder = RuntimeProviderControlBinder(
                authorizer = RuntimeProviderAuthorizer { RuntimeProviderAuthorization.Allowed },
                acceptor = host,
            )
            try {
                binder.openControlChannel().use { channel ->
                    val output = FileOutputStream(channel.fileDescriptor)
                    output.write(RuntimeProviderWireCodec.encodeRequest(9, RuntimeProviderRequest.Describe).toByteArray())
                    output.flush()
                    assertTrue(requestStarted.await(3, SECONDS))
                }
            } finally {
                completeRequest.countDown()
            }
            assertTrue(writeFailed.await(3, SECONDS))
            binder.openControlChannel().use { channel ->
                val output = FileOutputStream(channel.fileDescriptor)
                output.write(RuntimeProviderWireCodec.encodeRequest(10, RuntimeProviderRequest.Describe).toByteArray())
                output.flush()
                val response = JSONObject(FileInputStream(channel.fileDescriptor).bufferedReader().readLine())
                assertEquals(10, response.getInt("id"))
                assertTrue(response.has("result"))
            }
        }
    }

    @Test(timeout = 10_000)
    fun controlChannelDispatchesStructuredRequest() {
        val host = RuntimeProviderControlHost(
            handler = { _, request ->
                assertEquals(RuntimeProviderRequest.Describe, request.request)
                RuntimeProviderCallResult.Success("{\"protocolVersion\":1}")
            },
        )
        val binder = RuntimeProviderControlBinder(
            authorizer = RuntimeProviderAuthorizer { RuntimeProviderAuthorization.Allowed },
            acceptor = host,
        )
        val channel = binder.openControlChannel()
        try {
            FileOutputStream(channel.fileDescriptor).apply {
                write(RuntimeProviderWireCodec.encodeRequest(9, RuntimeProviderRequest.Describe).toByteArray())
                flush()
            }
            val response = JSONObject(
                BufferedReader(InputStreamReader(FileInputStream(channel.fileDescriptor))).readLine(),
            )
            assertEquals(9, response.getInt("id"))
            assertEquals(1, response.getJSONObject("result").getInt("protocolVersion"))
        } finally {
            channel.close()
            host.close()
        }
    }
}
