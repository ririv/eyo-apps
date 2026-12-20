package com.ririv.infinity.displaypane

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.browserdriver.BrowserDynamicToolCall
import com.ririv.infinity.browserdriver.BrowserDynamicToolResult
import com.ririv.infinity.browserdriver.BrowserDynamicToolRuntime
import com.ririv.infinity.browserdriver.BrowserSessionId
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RetainedBrowserPageInstrumentedTest {
    @Test fun anUnattachedBrowserCompletesRealDriverNavigationAndScreenshot() = verifyDriver { sessionId ->
        val page = RetainedBrowserPage(
            InstrumentationRegistry.getInstrumentation().targetContext, sessionId, null, Size(480, 640),
        )
        TestTarget(page.driverTarget, page::close)
    }

    @Test @SdkSuppress(minSdkVersion = 28)
    fun realDriverCompletesNavigationAndScreenshotAcrossProcesses() = withRemoteMessenger { messenger ->
        verifyDriver { TestTarget(createRemoteTarget(messenger)) }
    }

    @Test @SdkSuppress(minSdkVersion = 28)
    fun processExitWhileWaitingForHelloFailsThePendingTool() = withRemoteMessenger { messenger ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val responses = LinkedBlockingQueue<BrowserDynamicToolResult>()
        lateinit var runtime: BrowserDynamicToolRuntime
        instrumentation.runOnMainSync {
            runtime = BrowserDynamicToolRuntime { id -> runtime.bind(id, createRemoteTarget(messenger, exitBeforeHello = true)) }
            val namespace = JSONArray(runtime.dynamicToolsJson()).getJSONObject(0).getString("name")
            runtime.execute(BrowserDynamicToolCall("exiting-browser", "pending", namespace, "dom", """{"action":"observe"}""")) {
                responses.add(it)
            }
        }
        try {
            assertEquals(BrowserDynamicToolResult.Failed("浏览器进程已断开"), responses.poll(5, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync { runtime.closeAll() }
        }
    }

    @Test fun socketFlushesPayloadLargerThanBinderTransaction() {
        val endpoints = ParcelFileDescriptor.createSocketPair()
        val packets = LinkedBlockingQueue<String>()
        val disconnects = LinkedBlockingQueue<BrowserDriverSocketTransport.Disconnect>()
        val writer = BrowserDriverSocketTransport(endpoints[0], disconnects::add)
        val reader = BrowserDriverSocketTransport(endpoints[1], disconnects::add)
        val payload = "浏览器\n".repeat(150_000)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { reader.setIncomingMessageHandler(packets::add) }
            writer.send("hello")
            writer.send(payload)
            writer.close()
            assertEquals("hello", packets.poll(5, TimeUnit.SECONDS))
            assertTrue("大消息没有完整收到", payload == packets.poll(5, TimeUnit.SECONDS))
            assertEquals(BrowserDriverSocketTransport.Disconnect.PeerClosed, disconnects.poll(5, TimeUnit.SECONDS))
        } finally {
            writer.close()
            reader.close()
        }
    }

    private fun createRemoteTarget(messenger: Messenger, exitBeforeHello: Boolean = false) =
        RemoteBrowserDriverTarget { id, descriptor ->
            messenger.send(Message.obtain().apply {
                data = Bundle().apply {
                    putString("session", id)
                    putParcelable("endpoint", descriptor)
                    putBoolean("exitBeforeHello", exitBeforeHello)
                }
            })
        }

    private fun withRemoteMessenger(run: (Messenger) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connected = LinkedBlockingQueue<Messenger>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.add(Messenger(service)) }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent(context, RetainedBrowserTestService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            val messenger = checkNotNull(connected.poll(10, TimeUnit.SECONDS)) { "独立浏览器测试进程未连接" }
            run(messenger)
        } finally {
            context.unbindService(connection)
        }
    }

    private data class TestTarget(
        val driver: com.ririv.infinity.browserdriver.DriverSessionTarget,
        val close: () -> Unit = {},
    )

    private fun verifyDriver(createTarget: (BrowserSessionId) -> TestTarget) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = instrumentation.targetContext.cacheDir
        val fixture = File.createTempFile("retained-browser-", ".html", directory).apply {
            writeText("""<meta name="viewport" content="width=device-width,initial-scale=1">
                <body style="background:#2676b1"><h1>后台浏览器</h1></body>""".trimIndent())
        }
        val sessionId = BrowserSessionId("retained-browser-test")
        val responses = LinkedBlockingQueue<BrowserDynamicToolResult>()
        lateinit var runtime: BrowserDynamicToolRuntime
        lateinit var namespace: String
        var cleanup: (() -> Unit)? = null
        try {
            instrumentation.runOnMainSync {
                runtime = BrowserDynamicToolRuntime { requestedId ->
                    assertEquals(sessionId, requestedId)
                    check(cleanup == null) { "同一后台页面不应重新绑定驱动" }
                    val target = createTarget(requestedId)
                    cleanup = target.close
                    val binding = runtime.bind(requestedId, target.driver)
                    cleanup = { try { binding.close() } finally { target.close() } }
                }
                namespace = JSONArray(runtime.dynamicToolsJson()).getJSONObject(0).getString("name")
            }
            fun execute(callId: String, tool: String, arguments: JSONObject): JSONObject {
                instrumentation.runOnMainSync {
                    runtime.execute(BrowserDynamicToolCall(sessionId.value, callId, namespace, tool, arguments.toString())) {
                        responses.add(it)
                    }
                }
                val result = responses.poll(15, TimeUnit.SECONDS)
                check(result is BrowserDynamicToolResult.Completed) { "后台工具 $callId 未完成：$result" }
                return JSONObject(result.responseJson).also { assertTrue(it.toString(), it.getBoolean("success")) }
            }

            execute("navigate", "webview", JSONObject().put("action", "navigate").put("url", Uri.fromFile(fixture).toString()))
            val observed = execute("observe", "dom", JSONObject().put("action", "observe"))
            assertTrue(observed.toString(), observed.toString().contains("后台浏览器"))
            fun exchange(call: String, packet: JSONObject?): JSONObject {
                val input = JSONObject()
                if (packet != null) input.put("packet", packet)
                return JSONObject(execute(call, "cdp", input)
                    .getJSONArray("contentItems").getJSONObject(0).getString("text"))
            }
            val evaluation = exchange("cdp-evaluate", JSONObject().put("id", 812).put("method", "Runtime.evaluate")
                .put("params", JSONObject().put("expression", "console.log('wire-event');document.querySelector('h1').textContent")
                    .put("returnByValue", true)))
            val reply = evaluation.getJSONObject("response")
            assertEquals(812, reply.getInt("id"))
            assertEquals("后台浏览器", reply.getJSONObject("result").getJSONObject("result").getString("value"))
            val events = evaluation.getJSONArray("events").toString() + exchange("cdp-events", null).getJSONArray("events")
            assertTrue(events, events.contains("Runtime.consoleAPICalled") && events.contains("wire-event"))
            val unknown = exchange("cdp-unknown", JSONObject().put("id", 813).put("method", "Runtime.nonexistentForProtocolTest"))
                .getJSONObject("response")
            assertEquals(813, unknown.getInt("id"))
            assertTrue(unknown.toString(), unknown.has("error"))
            val shot = execute("screenshot", "webview", JSONObject().put("action", "screenshot"))
                .getJSONArray("contentItems").getJSONObject(0).getString("imageUrl")
            val bytes = Base64.decode(shot.substringAfter("base64,"), Base64.DEFAULT)
            val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            try {
                val density = instrumentation.targetContext.resources.displayMetrics.density
                // 截图使用页面画布，不使用创建页面时传入的手机视口。
                assertEquals((1280 * density).roundToInt(), bitmap.width)
                assertEquals((800 * density).roundToInt(), bitmap.height)
                assertEquals(Color.rgb(38, 118, 177), bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
            } finally {
                bitmap.recycle()
            }
        } finally {
            try {
                instrumentation.runOnMainSync {
                    try { runtime.closeAll() } finally { cleanup?.invoke() }
                }
            } finally {
                fixture.delete()
            }
        }
    }
}
