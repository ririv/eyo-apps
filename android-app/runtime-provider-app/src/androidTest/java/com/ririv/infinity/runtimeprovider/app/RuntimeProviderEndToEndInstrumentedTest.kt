package com.ririv.infinity.runtimeprovider.app

import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ririv.infinity.runtimeprovider.androidipc.IWaylandClientChannelSource
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderDisplayTarget
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderSessionId
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderWireCodec
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeProviderEndToEndInstrumentedTest {
    @Test(timeout = 10_000)
    fun 独立控制通道返回Provider描述() {
        val application = ApplicationProvider.getApplicationContext<RuntimeProviderApplication>()
        val channel = application.controlBinder.openControlChannel()
        try {
            val output = FileOutputStream(channel.fileDescriptor)
            output.write(
                RuntimeProviderWireCodec.encodeRequest(1, RuntimeProviderRequest.Describe)
                    .toByteArray(),
            )
            output.flush()
            val response = JSONObject(
                BufferedReader(InputStreamReader(FileInputStream(channel.fileDescriptor))).readLine(),
            )
            assertEquals(1, response.getInt("id"))
            assertEquals(1, response.getJSONObject("result").getInt("protocolVersion"))
            assertEquals("infinity-android", response.getJSONObject("result").getString("provider"))
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 30_000)
    fun displayLaunch将可用的WaylandSocket交给目标进程() {
        val application = ApplicationProvider.getApplicationContext<RuntimeProviderApplication>()
        val observedOwner = AtomicReference<String>()
        val waylandPeer = AtomicReference<ParcelFileDescriptor>()
        val source = object : IWaylandClientChannelSource.Stub() {
            override fun openClientChannel(threadId: String): ParcelFileDescriptor {
                observedOwner.set(threadId)
                val endpoints = ParcelFileDescriptor.createSocketPair()
                waylandPeer.set(endpoints[0])
                val message = "provider-wayland\n".toByteArray()
                Os.write(endpoints[0].fileDescriptor, message, 0, message.size)
                return endpoints[1]
            }
        }
        application.waylandBinder.attachClientChannelSource(source)
        try {
            application.controlBinder.openControlChannel().use { control ->
                val input = FileInputStream(control.fileDescriptor).bufferedReader()
                val output = FileOutputStream(control.fileDescriptor).bufferedWriter()
                fun call(id: Long, request: RuntimeProviderRequest): JSONObject {
                    output.write(RuntimeProviderWireCodec.encodeRequest(id, request))
                    output.flush()
                    return input.response(id.toInt()).getJSONObject("result")
                }

                val owner = "display-test-owner"
                val session = RuntimeProviderSessionId(
                    call(1, RuntimeProviderRequest.DisplayOpen(owner)).getString("sessionId"),
                )
                val result = call(
                    2,
                    RuntimeProviderRequest.DisplayLaunch(
                        session,
                        RuntimeProviderDisplayTarget.Executable("/system/bin/sh"),
                        listOf(
                            "-c",
                            "test \"\$WAYLAND_DISPLAY\" = infinity-provider || exit 89; " +
                                "read -r message <&\"\$WAYLAND_SOCKET\" || exit 90; " +
                                "printf '%s' \"\$message\"; " +
                                "printf 'provider-stderr' >&2; " +
                                "printf 'received' >&\"\$WAYLAND_SOCKET\" || exit 91; exit 7",
                        ),
                    ),
                )
                assertEquals(owner, observedOwner.get())
                assertEquals(7, result.getInt("exitCode"))
                assertEquals("provider-wayland", result.getString("stdout"))
                assertEquals("provider-stderr", result.getString("stderr"))
                val reply = FileInputStream(requireNotNull(waylandPeer.get()).fileDescriptor)
                assertEquals("received", reply.readBytes().decodeToString())
                call(3, RuntimeProviderRequest.DisplayClose(session))
            }
        } finally {
            application.waylandBinder.detachClientChannelSource(source)
            waylandPeer.getAndSet(null)?.close()
        }
    }

    @Test(timeout = 30_000)
    fun execServer为目标进程取得独立Wayland通道() {
        val application = ApplicationProvider.getApplicationContext<RuntimeProviderApplication>()
        val observedThreadId = AtomicReference<String>()
        val waylandServer = AtomicReference<ParcelFileDescriptor>()
        val source = object : IWaylandClientChannelSource.Stub() {
            override fun openClientChannel(threadId: String): ParcelFileDescriptor {
                observedThreadId.set(threadId)
                val endpoints = ParcelFileDescriptor.createReliableSocketPair()
                waylandServer.set(endpoints[0])
                return endpoints[1]
            }
        }
        application.waylandBinder.attachClientChannelSource(source)

        val channel = application.executionBinder.openChannel()
        try {
            BufferedReader(InputStreamReader(FileInputStream(channel.fileDescriptor))).let { reader ->
                BufferedWriter(OutputStreamWriter(FileOutputStream(channel.fileDescriptor))).let { writer ->
                    writer.request(
                        1,
                        "initialize",
                        JSONObject()
                            .put("clientName", "runtime-provider-device-test")
                            .put("resumeSessionId", JSONObject.NULL),
                    )
                    reader.response(1)
                    writer.notification("initialized", JSONObject())

                    val threadId = "019fdaf6-9fae-7580-9968-a0b7786578bd"
                    writer.request(
                        2,
                        "process/start",
                        JSONObject()
                            .put("processId", "wayland-check")
                            .put(
                                "metadata",
                                JSONObject()
                                    .put("threadId", threadId)
                                    .put("toolCallId", JSONObject.NULL),
                            )
                            .put(
                                "argv",
                                JSONArray(
                                    listOf(
                                        "/system/bin/sh",
                                        "-c",
                                        "test -n \"\$WAYLAND_SOCKET\" && " +
                                            "test -e \"/proc/self/fd/\$WAYLAND_SOCKET\" && " +
                                            "printf provider-wayland-ok",
                                    ),
                                ),
                            )
                            .put("cwd", "file:///")
                            .put("env", JSONObject())
                            .put("tty", false)
                            .put("pipeStdin", false)
                            .put("arg0", JSONObject.NULL),
                    )
                    reader.response(2)
                    var afterSeq: Any = JSONObject.NULL
                    var result = JSONObject()
                    var readAttempt = 0
                    while (readAttempt < 3 && !result.optBoolean("exited")) {
                        val requestId = 3 + readAttempt
                        writer.request(
                            requestId,
                            "process/read",
                            JSONObject()
                                .put("processId", "wayland-check")
                                .put("afterSeq", afterSeq)
                                .put("maxBytes", 4096)
                                .put("waitMs", 5_000),
                        )
                        result = reader.response(requestId).getJSONObject("result")
                        afterSeq = result.getLong("nextSeq")
                        readAttempt += 1
                    }

                    assertEquals(threadId, observedThreadId.get())
                    assertTrue(result.getBoolean("exited"))
                    assertEquals(0, result.getInt("exitCode"))
                    assertTrue(result.isNull("failure"))
                }
            }
        } finally {
            channel.close()
            runCatching { application.waylandBinder.detachClientChannelSource(source) }
            waylandServer.getAndSet(null)?.close()
        }
    }

    private fun BufferedWriter.request(id: Int, method: String, params: JSONObject) {
        write(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", method)
                .put("params", params)
                .toString(),
        )
        newLine()
        flush()
    }

    private fun BufferedWriter.notification(method: String, params: JSONObject) {
        write(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", method)
                .put("params", params)
                .toString(),
        )
        newLine()
        flush()
    }

    private fun BufferedReader.response(id: Int): JSONObject {
        while (true) {
            val message = JSONObject(requireNotNull(readLine()) { "exec-server 提前关闭" })
            if (message.optInt("id", -1) != id) continue
            check(!message.has("error")) { "exec-server 返回错误：$message" }
            return message
        }
    }
}
