package com.ririv.infinity.webui

import com.ririv.infinity.webui.protocol.ThreadReadParams
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Native foreground clients share the same embedded connection as the Web page. */
class NativeAppServerClient internal constructor(private val call: suspend (String) -> String) {
    data class ThreadSummary(
        val id: String, val title: String, val activity: NativeThreadActivity, val acceptsInput: Boolean,
        val waitingForUser: Boolean = false,
        val parentThreadId: String? = null,
    )
    sealed interface PendingInteraction { val key: String }

    data class HostRequest(val requestId: String, val kind: String, val payload: JSONObject) : PendingInteraction {
        override val key: String get() = JSONArray().put("host").put(kind).put(requestId).toString()
    }

    data class Request(val id: Any, val kind: ServerInteractionKind, val params: JSONObject) : PendingInteraction {
        // JSON 编码保留整数 ID 和字符串 ID 的区别。
        override val key: String get() = JSONArray().put(id).toString()
        companion object {
            internal fun parse(value: JSONObject): Request {
                val id = value.get("id")
                require(id is String || id is Int || id is Long) { "服务端请求 ID 类型无效" }
                val method = value.getString("method")
                val params = value.getJSONObject("params")
                val kind = checkNotNull(ServerInteractionKind.classify(method, params)) {
                    "恢复快照包含未支持的服务端待办：$method"
                }
                return Request(id, kind, params)
            }
        }
    }

    suspend fun attach() {
        // 接入同一个 UniFFI 连接时先后顺序不限，但双方要用同一份能力参数。
        rpc("ext/client/attach", JSONObject()
            .put("clientInfo", JSONObject().put("name", "app-ui").put("version", "0.0.1").put("title", "Eyo"))
            .put("capabilities", JSONObject().put("experimentalApi", true).put("requestAttestation", false)))
    }

    suspend fun listRecentThreads(): List<ThreadSummary> = rpc(
        "thread/list", JSONObject().put("limit", 100).put("archived", false)
            .put("sortKey", "recency_at").put("sortDirection", "desc").put("useStateDbOnly", true),
    ).getJSONArray("data").let { threads -> List(threads.length()) { parseThread(threads.getJSONObject(it)) } }

    suspend fun readThread(id: String): ThreadSummary =
        parseThread(rpc("thread/read", ThreadReadParams(id, includeTurns = false).toJson()).getJSONObject("thread")).also {
            check(it.id == id) { "会话状态对应了不同的会话" }
        }

    suspend fun loadedThreadIds(): Set<String> = buildSet {
        var cursor: String? = null
        do {
            val page = rpc("thread/loaded/list", JSONObject().put("cursor", cursor ?: JSONObject.NULL))
            val ids = page.getJSONArray("data")
            for (index in 0 until ids.length()) add(ids.getString(index))
            cursor = if (page.isNull("nextCursor")) null else page.getString("nextCursor")
        } while (cursor != null)
    }

    /** 实验接口与 Web 后台任务栏同源，只读取是否仍有运行的终端。 */
    suspend fun hasBackgroundTerminal(threadId: String): Boolean =
        rpc("thread/backgroundTerminals/list", JSONObject().put("threadId", threadId).put("limit", 1))
            .getJSONArray("data").length() > 0

    suspend fun resumeThread(id: String): ThreadSummary = parseThread(rpc(
        "thread/resume", JSONObject().put("threadId", id).put("excludeTurns", true),
    ).getJSONObject("thread")).also { check(it.id == id) { "恢复了不同的会话" } }

    suspend fun submitText(thread: String, text: String) {
        require(text.isNotBlank()) { "消息不能为空" }
        val current = readThread(thread)
        check(current.acceptsInput) { "当前会话只读" }
        val input = JSONArray().put(JSONObject().put("type", "text").put("text", text).put("textElements", JSONArray()))
        val params = JSONObject().put("threadId", thread).put("input", input)
            .put("clientUserMessageId", UUID.randomUUID().toString())
        when (current.activity) {
            NativeThreadActivity.ACTIVE -> rpc("thread/queue/add", params)
            NativeThreadActivity.IDLE -> rpc("turn/start", params)
            else -> error("当前会话尚未就绪，不能发送消息")
        }
    }

    suspend fun interrupt(thread: String) {
        val turn = rpc("thread/turns/list", JSONObject().put("threadId", thread).put("limit", 1)
            .put("sortDirection", "desc").put("itemsView", "notLoaded")).getJSONArray("data").optJSONObject(0)
        // 操作时读取最新轮次，且发送精确 ID；不能中断稍后启动的另一轮。
        if (turn?.optString("status") != "inProgress") return
        rpc("turn/interrupt", JSONObject().put("threadId", thread).put("turnId", turn.getString("id")))
    }

    suspend fun pending(thread: String): List<PendingInteraction> {
        val snapshot = rpc(ConversationHostInteractions.RESTORE_METHOD, JSONObject().put("threadIds", JSONArray().put(thread)))
        val hosts = snapshot.getJSONArray("hostRequests")
        val hostRequests = List(hosts.length()) { index ->
            val host = hosts.getJSONObject(index)
            check(host.getString("threadId") == thread) { "待办对应了不同的会话" }
            HostRequest(host.getString("requestId"), host.getString("kind"), host.getJSONObject("payload"))
        }
        return hostRequests + serverRequests(snapshot)
    }

    suspend fun pendingThreadIds(threads: List<String>): Set<String> {
        if (threads.isEmpty()) return emptySet()
        val snapshot = rpc(ConversationHostInteractions.RESTORE_METHOD,
            JSONObject().put("threadIds", JSONArray(threads)))
        return buildSet {
            val hosts = snapshot.getJSONArray("hostRequests")
            for (index in 0 until hosts.length()) add(hosts.getJSONObject(index).getString("threadId"))
            for (request in serverRequests(snapshot)) add(request.params.getString("threadId"))
        }.intersect(threads.toSet())
    }

    private fun serverRequests(snapshot: JSONObject): List<Request> = snapshot.getJSONArray("requests").let { requests ->
        List(requests.length()) { Request.parse(requests.getJSONObject(it)) }
    }

    suspend fun fileChangeDetails(request: Request): List<String> {
        require(request.kind == ServerInteractionKind.FILE_APPROVAL)
        val params = request.params
        val itemId = params.getString("itemId")
        val items = rpc("thread/items/list", JSONObject()
            .put("threadId", params.getString("threadId")).put("turnId", params.getString("turnId"))
            .put("limit", 30).put("sortDirection", "desc")).getJSONArray("data")
        val item = (0 until items.length()).asSequence().map { items.getJSONObject(it).getJSONObject("item") }
            .firstOrNull { it.optString("id") == itemId && it.optString("type") == "fileChange" }
            ?: return emptyList()
        val changes = item.getJSONArray("changes")
        val result = List(changes.length()) {
            val change = changes.getJSONObject(it)
            "${change.getString("path")}\n${change.getString("diff")}"
        }
        // 卡片不能在补丁被截断的情况下仍提交批准。
        return result.takeIf { it.size <= 5 && it.sumOf(String::length) <= 6_000 }.orEmpty()
    }

    suspend fun answer(thread: String, request: Request, result: JSONObject) {
        check(pending(thread).firstOrNull().let { it is Request && it.key == request.key && it.kind == request.kind }) { "待办已结束" }
        // 读取用于保护界面动作；同一个 ID 最终仍由 Rust 的待办表原子消费。
        val reply = JSONObject().put("jsonrpc", "2.0").put("id", request.id).put("result", result)
        check(call(reply.toString()).isEmpty()) { "服务端请求回执不应产生新的响应" }
    }

    suspend fun answerExecutionApproval(thread: String, request: HostRequest, decision: JSONObject) {
        require(request.kind == "executionApproval")
        rpc("ext/executionEnvironment/approval", JSONObject().put("type", "decide")
            .put("threadId", thread).put("requestId", request.requestId).put("decision", decision))
    }

    private suspend fun rpc(method: String, params: JSONObject): JSONObject {
        val id = "android-floating-${UUID.randomUUID()}"
        val response = JSONObject(call(JSONObject()
            .put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params).toString()))
        check(response.optString("id") == id) { "$method 回执 ID 不匹配" }
        if (response.has("error")) error("$method 失败（${response.getJSONObject("error").getInt("code")}）")
        return response.getJSONObject("result")
    }

    private fun parseThread(thread: JSONObject): ThreadSummary =
        ThreadSummary(
            thread.getString("id"),
            thread.optString("name", "").takeUnless { thread.isNull("name") || it.isBlank() }
                ?: thread.optString("preview", ""),
            parseNativeThreadActivity(thread.optJSONObject("status")),
            when (val capability = thread.opt("canAcceptDirectInput")) {
                is Boolean -> capability
                else -> thread.isNull("parentThreadId")
            },
            nativeThreadWaitsForUser(thread.optJSONObject("status")),
            if (thread.isNull("parentThreadId")) null else thread.getString("parentThreadId"),
        )
}

fun parseNativeThreadActivity(value: JSONObject?): NativeThreadActivity = when (value?.optString("type")) {
    "notLoaded" -> NativeThreadActivity.NOT_LOADED
    "idle" -> NativeThreadActivity.IDLE
    "active" -> NativeThreadActivity.ACTIVE
    "systemError" -> NativeThreadActivity.SYSTEM_ERROR
    else -> NativeThreadActivity.UNAVAILABLE
}

fun nativeThreadWaitsForUser(status: JSONObject?): Boolean {
    val flags = status?.optJSONArray("activeFlags") ?: return false
    return (0 until flags.length()).any {
        flags.getString(it) in setOf("waitingOnApproval", "waitingOnUserInput")
    }
}
