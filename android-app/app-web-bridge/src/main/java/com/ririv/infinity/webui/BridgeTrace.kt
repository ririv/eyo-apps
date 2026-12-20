package com.ririv.infinity.webui

import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/** 调试包的桥接取证。不采集业务 ID、载荷、地址、错误详情或流式增量。 */
internal class BridgeTrace(private val enabled: Boolean) {
    companion object {
        private const val TAG = "InfinityBridge"
        private val sequence = AtomicLong()

        internal fun tracks(method: String) = when (method) {
            "thread/started", "thread/closed",
            "turn/started", "turn/completed",
            "host/appServerBackgrounded", "host/appServerResumed", "host/appServerDisconnected",
            -> true
            else -> false
        }
    }

    fun begin(method: String, source: String, host: Int): Long? {
        if (!enabled || !tracks(method)) return null
        val seq = sequence.incrementAndGet()
        Log.d(TAG, "host=$host seq=$seq source=$source method=$method")
        return seq
    }

    fun posted(seq: Long, result: String) {
        if (enabled) Log.d(TAG, "seq=$seq port=$result")
    }

    fun lifecycle(host: Int, stage: String) {
        if (enabled) Log.d(TAG, "host=$host stage=$stage")
    }
}
