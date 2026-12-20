package com.ririv.infinity.webui

import android.content.Context
import android.util.Log
import com.ririv.infinity.MainActivity
import com.ririv.infinity.phonecontrol.PhoneControlApproval
import com.ririv.infinity.phonecontrol.PhoneControlDecision
import com.ririv.infinity.webui.authorization.AuthorizationBrowserController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Both Android floating surfaces use the same pending queue, projection and reply validation. */
internal class FloatingConversationInteractions(
    context: Context,
    private val host: AndroidAgentHost,
    private val phoneApproval: PhoneControlApproval,
) {
    data class Pending(
        val request: NativeAppServerClient.PendingInteraction,
        val card: FloatingPendingInteraction,
    )

    enum class Reply { APPLIED, FILE_FEEDBACK, OPENED_AUTHORIZATION, EXPIRED }

    private val projector = FloatingInteractionProjection(context)
    private val browser by lazy { AuthorizationBrowserController(context, MainActivity::class.java) }
    private val submissions = Mutex()
    private val client get() = host.nativeClient

    fun watch(thread: String, report: (Exception) -> Unit) = channelFlow {
        val refresh = Channel<Unit>(Channel.CONFLATED)
        // 先开始观察，再读取快照。等待读取时到达的通知只需再读最新快照。
        launch(start = CoroutineStart.UNDISPATCHED) {
            host.conversationEvents.follow(thread) { refresh.trySend(Unit) }.collect {
                if (NativeConversationEvents.changesPendingInteractions(it)) refresh.trySend(Unit)
            }
        }
        for (ignored in refresh) {
            try {
                send(read(thread))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report(error)
            }
        }
    }

    suspend fun read(thread: String): Pending? {
        val request = client.pending(thread).firstOrNull() ?: return null
        val card = when (request) {
            is NativeAppServerClient.Request -> projector.build(request, fileDetails(request))
            is NativeAppServerClient.HostRequest -> projector.buildHost(request)
        }
        return Pending(request, card)
    }

    suspend fun reply(thread: String, key: String, action: String, values: JSONObject,
        isCurrent: () -> Boolean,
    ): Reply = submissions.withLock {
        if (!isCurrent()) return@withLock Reply.EXPIRED
        val current = read(thread)?.takeIf { it.card.key == key } ?: return@withLock Reply.EXPIRED
        if (!isCurrent()) return@withLock Reply.EXPIRED
        val url = current.card.authorizationUrls[action]
        if (url != null) {
            // 浏览器控制器等服务连接，不阻塞主线程。
            withContext(Dispatchers.IO) { browser.open(url) }
            return@withLock Reply.OPENED_AUTHORIZATION
        }
        val result = checkNotNull(current.card.actions[action]) { "待办操作已失效" }(values)
        when (val request = current.request) {
            is NativeAppServerClient.Request -> {
                client.answer(thread, request, result)
                if (request.kind == ServerInteractionKind.FILE_APPROVAL && action == "cancel")
                    return@withLock Reply.FILE_FEEDBACK
            }
            is NativeAppServerClient.HostRequest -> when (request.kind) {
                "executionApproval" -> client.answerExecutionApproval(thread, request, result)
                "phoneControlApproval" -> {
                    val decision = when (result.getString("decision")) {
                        "accept" -> PhoneControlDecision.ACCEPT
                        "decline" -> PhoneControlDecision.DECLINE
                        else -> error("未知手机操控授权操作")
                    }
                    check(phoneApproval.decide(thread, request.requestId, decision)) { "手机操控授权已结束" }
                }
                else -> error("待办没有原生答复入口")
            }
        }
        Reply.APPLIED
    }

    private suspend fun fileDetails(request: NativeAppServerClient.Request): List<String> {
        if (request.kind != ServerInteractionKind.FILE_APPROVAL) return emptyList()
        return try {
            client.fileChangeDetails(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("FloatingInteractions", "file change not reviewable type=${error.javaClass.simpleName}")
            emptyList() // 缺少原始改动时，卡片明确禁用批准，仍可拒绝或中止。
        }
    }
}
