package com.ririv.infinity.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Receives results returned by Termux through the one-shot PendingIntent contract. */
class TermuxCommandResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val requestId = intent.getIntExtra(EXTRA_REQUEST_ID, INVALID_REQUEST_ID)
        if (requestId != INVALID_REQUEST_ID) {
            TermuxCommandResultRegistry.complete(requestId, intent)
        }
    }

    companion object {
        internal const val EXTRA_REQUEST_ID =
            "com.ririv.infinity.webui.extra.TERMUX_COMMAND_REQUEST_ID"
        private const val INVALID_REQUEST_ID = -1
    }
}

internal data class PendingTermuxCommandResult(
    val requestId: Int,
    val future: CompletableFuture<Intent>,
)

/** Keeps each PendingIntent result bound to exactly one command request. */
internal object TermuxCommandResultRegistry {
    private val nextRequestId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableFuture<Intent>>()

    fun register(): PendingTermuxCommandResult {
        val requestId = nextRequestId.getAndUpdate { current ->
            if (current == Int.MAX_VALUE) 1 else current + 1
        }
        val future = CompletableFuture<Intent>()
        check(pending.putIfAbsent(requestId, future) == null) {
            "Termux 命令请求 ID 冲突：$requestId"
        }
        return PendingTermuxCommandResult(requestId, future)
    }

    fun complete(requestId: Int, intent: Intent) {
        pending.remove(requestId)?.complete(intent)
    }

    fun cancel(requestId: Int) {
        pending.remove(requestId)?.cancel(false)
    }
}
