package com.ririv.guidanceprobe

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.RemoteComposePlayer
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import org.json.JSONException

/** Mounts a non-interactive player in the same kind of window as main-screen captions. */
@SuppressLint("RestrictedApiAndroidX", "RestrictedApi")
internal class RemoteGuidancePreview(context: Context) {
    private val overlay = PrimaryScreenPassiveOverlay(context)
    private var mounted: GuidancePlayer? = null
    private var offset = 0f

    fun show(onRejected: (String) -> Unit, buildDocument: (View) -> RemoteDocument) {
        clear()
        val player = GuidancePlayer(overlay.windowContext).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        player.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (mounted === player && player.width > 0 && player.height > 0 &&
                ((right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop))
            ) {
                try {
                    player.setDocument(buildDocument(player))
                    if (offset != 0f) player.setMarkerOffset(offset)
                } catch (error: JSONException) {
                    player.post { if (mounted === player) onRejected(error.message.orEmpty()) }
                } catch (error: IllegalArgumentException) {
                    player.post { if (mounted === player) onRejected(error.message.orEmpty()) }
                }
            }
        }
        overlay.attachGuidance(player)
        mounted = player
        overlay.showGuidance(player)
    }

    fun move(dx: Float) {
        offset = dx
        mounted?.setMarkerOffset(dx)
    }

    fun clear() {
        val player = mounted ?: return
        mounted = null
        offset = 0f
        overlay.detachGuidance(player)
    }

    private class GuidancePlayer(context: Context) : RemoteComposePlayer(context) {
        fun setMarkerOffset(value: Float) {
            setLocalFloat(GuidanceDocument.OFFSET, value)
            // alpha26 更新文档变量，但静止画面不会自动要求 Android 重绘内部 View。
            mInner.postInvalidateOnAnimation()
        }
    }
}
