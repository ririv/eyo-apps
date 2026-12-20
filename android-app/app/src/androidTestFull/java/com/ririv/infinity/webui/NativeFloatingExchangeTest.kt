package com.ririv.infinity.webui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.InfinityApplication
import com.ririv.infinity.phonecontrol.PhoneControlDecision
import com.ririv.infinity.phonecontrol.PhoneControlPrompt
import com.ririv.infinity.phonecontrol.PhoneControlToolCall
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 用手机自身的临时模型服务测试实际嵌入式 Rust 通道，不请求真实账号或改动本机模型设置。 */
@RunWith(AndroidJUnit4::class)
class NativeFloatingExchangeTest {
    @Test
    fun nativeCommandApprovalShowsReasonAndRetainsTheFullCommandForReview() {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        val projection = FloatingInteractionProjection(app)
        val params = JSONObject().put("command", "pwd\nls -la").put("cwd", "/workspace")
            .put("reason", "查看目录内容")
        fun card() = projection.build(NativeAppServerClient.Request(1, ServerInteractionKind.COMMAND_APPROVAL, params))
        val withReason = card()
        assertEquals("查看目录内容", withReason.projection.getJSONArray("details").getString(0))
        assertEquals(1, withReason.projection.getJSONArray("details").length())
        val command = withReason.projection.getJSONObject("command")
        assertEquals("pwd\nls -la", command.getString("text"))
        assertEquals("/workspace", command.getString("cwd"))
        params.remove("reason")
        assertEquals("pwd\nls -la", card().projection.getJSONObject("command").getString("text"))
        assertEquals(setOf("accept", "decline", "cancel"), card().actions.keys)
    }

    @Test
    fun sharedHostSnapshotAndInvalidationWorkWithoutWebView() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        val session = app.agentSession
        val client = session.host.nativeClient
        assertFalse(session.hasWindow)
        LocalResponseServer().use { server ->
            withTimeout(30_000) { client.attach() }
            val threadId = startThread(session, server.port)
            val changed = Channel<Unit>(Channel.UNLIMITED)
            val subscription = launch(start = CoroutineStart.UNDISPATCHED) {
                session.host.conversationEvents.follow(threadId).collect { event ->
                    if (event.getString("method") == "host/interaction/changed") changed.send(Unit)
                }
            }
            val decision = async(start = CoroutineStart.LAZY) {
                session.phoneControlApproval.request(PhoneControlToolCall(threadId, "test-turn"), PhoneControlPrompt.Adb)
            }
            try {
                // 先完成一次恢复；与真实窗口一样，快照不依赖 WebView 是否已经绑定。
                assertTrue(client.pending(threadId).isEmpty())
                decision.start()
                withTimeout(5_000) { changed.receive() }
                val phone = client.pending(threadId).single() as NativeAppServerClient.HostRequest
                assertEquals("phoneControlApproval", phone.kind)
                val restore = JSONObject().put("jsonrpc", "2.0").put("id", "host-fixture")
                    .put("method", "ext/interaction/restore")
                    .put("params", JSONObject().put("threadIds", JSONArray().put(threadId)))
                val raw = JSONObject(session.host.callFromClient(restore.toString())).getJSONObject("result")
                assertEquals(phone.requestId, raw.getJSONArray("hostRequests").getJSONObject(0).getString("requestId"))
                val card = FloatingInteractionProjection(app).buildHost(phone)
                assertEquals("waiting", card.projection.getString("type"))
                assertTrue(card.actions.containsKey("decline"))
                assertTrue(session.phoneControlApproval.decide(threadId, phone.requestId, PhoneControlDecision.DECLINE))
                assertEquals(PhoneControlDecision.DECLINE, decision.await())
                withTimeout(5_000) { changed.receive() }
                assertTrue(client.pending(threadId).isEmpty())
            } finally {
                decision.cancelAndJoin()
                subscription.cancelAndJoin()
                unsubscribe(session, threadId)
            }
        }
    }

    @Test
    fun twoFloatingSubscribersShareOneQueueAndCannotReplyTwice() = runBlocking {
        val session = ApplicationProvider.getApplicationContext<InfinityApplication>().agentSession
        val interactions = session.floatingInteractions
        assertFalse(session.hasWindow)
        LocalResponseServer().use { server ->
            withTimeout(30_000) { session.host.nativeClient.attach() }
            val id = startThread(session, server.port)
            val first = Channel<FloatingConversationInteractions.Pending?>(Channel.UNLIMITED)
            val second = Channel<FloatingConversationInteractions.Pending?>(Channel.UNLIMITED)
            val firstWindow = launch { interactions.watch(id) { throw it }.collect { first.send(it) } }
            val secondWindow = launch { interactions.watch(id) { throw it }.collect { second.send(it) } }
            val decision = async(start = CoroutineStart.LAZY) {
                session.phoneControlApproval.request(PhoneControlToolCall(id, "shared-test-turn"), PhoneControlPrompt.Adb)
            }
            try {
                withTimeout(10_000) {
                    assertEquals(null, first.receive())
                    assertEquals(null, second.receive())
                    decision.start()
                    val firstCard = checkNotNull(first.receive()).card
                    val secondCard = checkNotNull(second.receive()).card
                    assertEquals(firstCard.key, secondCard.key)
                    assertEquals(firstCard.actions.keys, secondCard.actions.keys)
                    assertEquals(FloatingConversationInteractions.Reply.APPLIED,
                        interactions.reply(id, firstCard.key, "decline", JSONObject()) { true })
                    assertEquals(PhoneControlDecision.DECLINE, decision.await())
                    assertEquals(FloatingConversationInteractions.Reply.EXPIRED,
                        interactions.reply(id, secondCard.key, "decline", JSONObject()) { true })
                    assertEquals(null, first.receive())
                    assertEquals(null, second.receive())
                }
            } finally {
                decision.cancelAndJoin()
                firstWindow.cancelAndJoin()
                secondWindow.cancelAndJoin()
                unsubscribe(session, id)
            }
        }
    }

    @Test
    fun hostCardsWithoutNativeFormsHaveNoCardActions() {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        val projection = FloatingInteractionProjection(app)
        val card = projection.buildHost(NativeAppServerClient.HostRequest("request", "futureCard", JSONObject()))
        assertEquals("waiting", card.projection.getString("type"))
        assertTrue(card.actions.isEmpty())
    }

    @Test
    fun nativeInputReceivesStreamWithoutMainWebView() = runBlocking {
        val session = ApplicationProvider.getApplicationContext<InfinityApplication>().agentSession
        assertFalse(session.hasWindow)
        val firstPreview = CompletableFuture<Unit>()
        LocalResponseServer(afterFirstText = { firstPreview.get(15, java.util.concurrent.TimeUnit.SECONDS) }).use { server ->
            val client = session.host.nativeClient
            withTimeout(30_000) { client.attach() }
            val id = startThread(session, server.port)
            val previews = Channel<JSONObject>(Channel.UNLIMITED)
            val subtitles = FloatingReplyStream()
            val completed = CompletableDeferred<String>()
            val caption = CompletableDeferred<FloatingUserCaption>()
            val subscribed = CompletableDeferred<Unit>()
            val subscription = launch {
                session.host.conversationEvents.follow(id) { subscribed.complete(Unit) }.collect { event ->
                    FloatingUserCaption.fromEvent(event)?.let { caption.complete(it) }
                    subtitles.accept(event).forEach { previews.send(it) }
                    if (event.getString("method") == "turn/completed") {
                        completed.complete(event.getJSONObject("params").getJSONObject("turn").getString("status"))
                    }
                }
            }
            try {
                withTimeout(5_000) { subscribed.await() }
                withTimeout(20_000) { client.submitText(id, "Infinity Android fixture") }
                assertEquals("Infinity Android fixture", withTimeout(20_000) { caption.await().text })
                // 服务器尚未发送后半句、标点和完成事件。等整段才输出会在这里超时。
                val first = withTimeout(12_000) { previews.receive() }
                assertEquals("streaming", first.getString("phase"))
                assertEquals("原", first.getJSONArray("runs").getJSONObject(0).getString("text"))
                firstPreview.complete(Unit)
                val second = withTimeout(5_000) { previews.receive() }
                assertEquals(first.getString("id"), second.getString("id"))
                assertEquals("streaming", second.getString("phase"))
                assertEquals("原生。", second.getJSONArray("runs").getJSONObject(0).getString("text"))
                assertEquals("completed", withTimeout(20_000) { completed.await() })
                assertFalse(session.hasWindow)
            } finally {
                subscription.cancel()
                unsubscribe(session, id)
            }
        }
    }

    @Test
    fun watchingFloatingSurfaceReceivesCommandApprovalAndClearsOnRejectionWithoutWebView() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        val session = app.agentSession
        val client = session.host.nativeClient
        assertFalse(session.hasWindow)
        LocalResponseServer(FixtureResponse.CommandApproval).use { server ->
            withTimeout(30_000) { client.attach() }
            val id = startThread(session, server.port, FixtureResponse.CommandApproval)
            val cards = Channel<FloatingConversationInteractions.Pending?>(Channel.UNLIMITED)
            val interactions = session.floatingInteractions
            val window = launch { interactions.watch(id) { throw it }.collect { cards.send(it) } }
            try {
                assertEquals(null, withTimeout(10_000) { cards.receive() })
                withTimeout(20_000) { client.submitText(id, "Infinity Android approval fixture") }
                val pending = withTimeout(20_000) { cards.receiveAsFlow().filterNotNull().first() }
                val request = pending.request as NativeAppServerClient.Request
                assertEquals(ServerInteractionKind.COMMAND_APPROVAL, request.kind)
                val rejection = checkNotNull(pending.card.actions.keys.firstOrNull { it in setOf("decline", "cancel") }) {
                    "宿主未提供拒绝或中止操作：${pending.card.actions.keys}"
                }
                assertEquals(FloatingConversationInteractions.Reply.APPLIED,
                    interactions.reply(id, pending.card.key, rejection, JSONObject()) { true })
                withTimeout(10_000) { cards.receiveAsFlow().first { it == null } }
                assertFalse(session.hasWindow)
            } finally {
                window.cancelAndJoin()
                unsubscribe(session, id)
            }
        }
    }

    @Test
    fun execCommandRunsAnExecutableAddedAfterInstall() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<InfinityApplication>()
        val probe = File(app.cacheDir, "full-native-exec-probe")
        val args = InstrumentationRegistry.getArguments()
        val probeTarget = args.getString("expectedTargetSdk")
        if (probeTarget == null) {
            assumeTrue("请先将未随 APK 发布的 ARM64 探针放入测试目标应用缓存", probe.isFile)
        }
        assertTrue("缺少测试探针：${probe.absolutePath}", probe.isFile)
        val expectedTarget = probeTarget?.toInt() ?: 28
        assertEquals(expectedTarget, app.applicationInfo.targetSdkVersion)
        val session = app.agentSession
        val client = session.host.nativeClient
        val fixture = FixtureResponse.LocalExecutable(probe.absolutePath)
        LocalResponseServer(fixture).use { server ->
            withTimeout(30_000) { client.attach() }
            val id = startThread(session, server.port, fixture)
            val completed = CompletableDeferred<JSONObject>()
            val subscribed = CompletableDeferred<Unit>()
            val events = launch {
                session.host.conversationEvents.follow(id) { subscribed.complete(Unit) }.collect { event ->
                    if (event.getString("method") == "item/completed") {
                        val item = event.getJSONObject("params").getJSONObject("item")
                        if (item.getString("type") == "commandExecution") completed.complete(item)
                    }
                }
            }
            try {
                withTimeout(10_000) { subscribed.await() }
                withTimeout(20_000) { client.submitText(id, "Run the local native executable fixture.") }
                val item = withTimeout(30_000) { completed.await() }
                val output = item.optString("aggregatedOutput")
                if (expectedTarget == 28) {
                    assertEquals(item.toString(), 0, item.optInt("exitCode", -1))
                    assertTrue(item.toString(), output.contains("INFINITY_PRIVATE_ELF_OK"))
                } else {
                    assertFalse(item.toString(), output.contains("INFINITY_PRIVATE_ELF_OK"))
                    assertTrue(item.toString(), output.contains("Permission denied", ignoreCase = true))
                }
            } finally {
                events.cancelAndJoin()
                unsubscribe(session, id)
            }
        }
    }

    private sealed interface FixtureResponse {
        data object Text : FixtureResponse
        data object CommandApproval : FixtureResponse
        data class LocalExecutable(val path: String) : FixtureResponse
    }

    private suspend fun startThread(
        session: AppAgentSession, port: Int, fixture: FixtureResponse = FixtureResponse.Text,
    ): String {
        val params = JSONObject().put("ephemeral", true).put("model", "gpt-5.2")
            .put("modelProvider", "android-floating-fixture")
            .put("config", JSONObject()
                .put("model_providers.android-floating-fixture.name", "Android floating fixture")
                .put("model_providers.android-floating-fixture.base_url", "http://127.0.0.1:$port/v1")
                .put("model_providers.android-floating-fixture.requires_openai_auth", false)
                .put("model_providers.android-floating-fixture.request_max_retries", 0)
                .put("model_providers.android-floating-fixture.stream_max_retries", 0))
        when (fixture) {
            FixtureResponse.Text -> Unit
            FixtureResponse.CommandApproval -> {
                params.put("approvalPolicy", "on-request")
                params.put("sandbox", "workspace-write")
            }
            is FixtureResponse.LocalExecutable -> {
                // 只隔离测量 Android 的执行策略，不改变用户会话的权限。
                params.put("approvalPolicy", "never")
                params.put("sandbox", "danger-full-access")
            }
        }
        val start = JSONObject().put("jsonrpc", "2.0").put("id", "floating-fixture-thread")
            .put("method", "thread/start").put("params", params)
        val response = JSONObject(withTimeout(20_000) { session.host.callFromClient(start.toString()) })
        check(response.has("result")) { "临时会话启动失败：${response.optJSONObject("error")?.optInt("code")}" }
        return response.getJSONObject("result").getJSONObject("thread").getString("id")
    }

    private suspend fun unsubscribe(session: AppAgentSession, id: String) {
        session.host.callFromClient(JSONObject().put("jsonrpc", "2.0").put("id", "floating-fixture-unsubscribe")
            .put("method", "thread/unsubscribe").put("params", JSONObject().put("threadId", id)).toString())
    }

    private class LocalResponseServer(
        private val fixture: FixtureResponse = FixtureResponse.Text,
        private val afterFirstText: () -> Unit = {},
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = socket.localPort
        private val error = CompletableFuture<Throwable?>()
        private val worker = thread(name = "floating-fixture-sse", isDaemon = true) {
            var responses = 0
            try {
                while (!socket.isClosed) socket.accept().use { request ->
                    request.soTimeout = 6_000
                    val input = BufferedInputStream(request.getInputStream())
                    val requestLine = input.line()
                    var contentLength = 0
                    var line = input.line()
                    while (line.isNotEmpty()) {
                        if (line.startsWith("content-length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toInt()
                        }
                        line = input.line()
                    }
                    repeat(contentLength) { check(input.read() >= 0) }
                    val output = request.getOutputStream()
                    if (requestLine.startsWith("POST /v1/responses ")) {
                        output.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                            "Connection: close\r\n\r\n").toByteArray())
                        val frames = if (responses++ > 0) events else when (fixture) {
                            FixtureResponse.Text -> events
                            FixtureResponse.CommandApproval -> approvalEvents
                            is FixtureResponse.LocalExecutable -> execEvents(fixture.path)
                        }
                        for (event in frames) {
                            output.write("data: $event\n\n".toByteArray())
                            output.flush()
                            if (event == events[2]) afterFirstText()
                        }
                    } else {
                        output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                }
                error.complete(null)
            } catch (failure: Exception) {
                error.complete(if (socket.isClosed) null else failure)
            }
        }

        override fun close() {
            socket.close()
            worker.join(2_000)
            if (error.isDone) error.get()?.let { throw IllegalStateException("本地测试模型失败", it) }
        }

        private fun InputStream.line(): String = buildString {
            while (true) {
                val ch = read()
                if (ch < 0 || ch == 10) break
                if (ch != 13) append(ch.toChar())
            }
        }

        private companion object {
            fun execEvents(command: String): List<String> {
                val item = JSONObject().put("type", "function_call").put("name", "exec_command")
                    .put("call_id", "private-native-executable")
                    .put("arguments", JSONObject().put("cmd", command).toString())
                return listOf(
                    """{"type":"response.created","response":{"id":"local-native"}}""",
                    JSONObject().put("type", "response.output_item.done").put("item", item).toString(),
                    """{"type":"response.completed","response":{"id":"local-native","usage":{"input_tokens":1,"output_tokens":0,"total_tokens":1}}}""",
                )
            }

            val events = listOf(
                """{"type":"response.created","response":{"id":"local-fixture"}}""",
                """{"type":"response.output_item.added","item":{"type":"message","role":"assistant","id":"m","content":[{"type":"output_text","text":""}]}}""",
                """{"type":"response.output_text.delta","delta":"原"}""",
                """{"type":"response.output_text.delta","delta":"生。"}""",
                """{"type":"response.output_item.done","item":{"type":"message","role":"assistant","id":"m","content":[{"type":"output_text","text":"原生。"}]}}""",
                """{"type":"response.completed","response":{"id":"local-fixture","usage":{"input_tokens":1,"output_tokens":1,"total_tokens":2}}}""",
            )
            val approvalEvents = listOf(
                """{"type":"response.created","response":{"id":"local-approval"}}""",
                """{"type":"response.output_item.done","item":{"type":"function_call","name":"exec_command","call_id":"approval-fixture","arguments":"{\"cmd\":\"pwd\",\"sandbox_permissions\":\"require_escalated\",\"justification\":\"Infinity fixture: this request will be declined.\"}"}}""",
                """{"type":"response.completed","response":{"id":"local-approval","usage":{"input_tokens":1,"output_tokens":0,"total_tokens":1}}}""",
            )
        }
    }
}
