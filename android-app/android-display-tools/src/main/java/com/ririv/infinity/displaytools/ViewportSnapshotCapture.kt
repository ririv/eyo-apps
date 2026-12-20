package com.ririv.infinity.displaytools

import android.graphics.Bitmap
import android.util.Base64
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** 网页和 Agent 工具共用的副屏截图入口；实际截图由当前副屏提供。 */
class ViewportSnapshotCapture {
    @Volatile
    private var provider: ((AgentViewportThreadId, (Bitmap?) -> Unit) -> Boolean)? = null

    fun setProvider(provider: ((AgentViewportThreadId, (Bitmap?) -> Unit) -> Boolean)?) {
        this.provider = provider
    }

    suspend fun capture(threadId: AgentViewportThreadId): String? {
        val provider = provider ?: return null
        val completed = AtomicBoolean(false)
        val bitmap = suspendCancellableCoroutine<Bitmap?> { continuation ->
            continuation.invokeOnCancellation { completed.set(true) }
            if (!provider.invoke(threadId) { captured ->
                    if (completed.compareAndSet(false, true)) {
                        if (continuation.isActive) {
                            continuation.resume(captured)
                        } else {
                            captured?.recycle()
                        }
                    } else {
                        captured?.recycle()
                    }
                } && completed.compareAndSet(false, true) && continuation.isActive) {
                continuation.resume(null)
            }
        } ?: return null
        return encodeOwnedViewportBitmap(bitmap)
    }
}

/** Encodes an owned viewport snapshot off the UI thread and releases the bitmap. */
suspend fun encodeOwnedViewportBitmap(bitmap: Bitmap): String = try {
    withContext(Dispatchers.Default) {
        ByteArrayOutputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "无法编码副屏截图" }
            val encoded = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
            "data:image/png;base64,$encoded"
        }
    }
} finally {
    bitmap.recycle()
}
