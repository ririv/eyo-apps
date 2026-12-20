package com.ririv.infinity.webui

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class NativeThreadActivity {
    NOT_LOADED, IDLE, ACTIVE, SYSTEM_ERROR, UNAVAILABLE,
}

/** 只读取当前会话状态，不加载历史，也不抢占处理审批请求的界面绑定。 */
class NativeConversationActivity internal constructor(
    private val client: NativeAppServerClient,
    private val onReadFailure: (Exception) -> Unit,
) {
    private class Watch(val threadId: String, private val publish: (NativeThreadActivity) -> Unit) {
        private enum class Source { AWAITING_READ, SNAPSHOT, NOTIFICATION }

        private var source = Source.AWAITING_READ

        @Synchronized
        fun seed(activity: NativeThreadActivity) {
            // 订阅期间已经收到新通知时，迟到的快照不能把状态倒回去。
            if (source == Source.AWAITING_READ) {
                source = Source.SNAPSHOT
                publish(activity)
            }
        }

        @Synchronized
        fun notify(activity: NativeThreadActivity) {
            source = Source.NOTIFICATION
            publish(activity)
        }
    }

    private val watches = ConcurrentHashMap.newKeySet<Watch>()

    fun follow(threadId: String): Flow<NativeThreadActivity> = callbackFlow {
        require(threadId.isNotBlank()) { "当前会话 ID 不能为空" }
        val watch = Watch(threadId) { trySend(it) }
        watches.add(watch)
        launch {
            val activity = try {
                client.attach()
                client.readThread(threadId).activity
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onReadFailure(error)
                NativeThreadActivity.UNAVAILABLE
            }
            watch.seed(activity)
        }
        awaitClose { watches.remove(watch) }
        // 只接收目标会话低频的状态变化；不能合并「开始 → 结束」两个事件，否则会丢未读转换。
    }.buffer(Channel.UNLIMITED).distinctUntilChanged()

    internal fun observe(notification: JSONObject) {
        if (notification.optString("method") != "thread/status/changed") return
        val params = notification.optJSONObject("params") ?: return
        val threadId = params.optString("threadId")
        if (threadId.isBlank()) return
        val activity = parseNativeThreadActivity(params.optJSONObject("status"))
        watches.forEach { watch ->
            if (watch.threadId == threadId) watch.notify(activity)
        }
    }

}
