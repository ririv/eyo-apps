package com.ririv.infinity.floatingchat

import android.content.Context
import android.os.IBinder
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** 应用内由 WindowManager 承载，应用外挂到指针与回复共用的被动窗口。 */
internal class FloatingChatReplyWindow(
    context: Context,
    private val windows: WindowManager,
    private val windowTarget: ChatWindowTarget,
    params: WindowManager.LayoutParams,
    density: Float,
    private val passiveWindowOpacity: Float,
) {
    val view = FrameLayout(context)
    private val replyParams = params
        .apply {
            // 应用内回复窗仍不可聚焦，但必须叠在 IME 后方，避免系统把键盘触摸判为被遮挡。
            if (windowTarget is ChatWindowTarget.InApp) {
                flags = flags or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            }
            height = (360 * density).roundToInt()
            alpha = 0f
        }

    var bottom: Int
        get() = replyParams.y
        set(value) { replyParams.y = value }

    fun setInAppParent(token: IBinder) {
        check(windowTarget is ChatWindowTarget.InApp)
        replyParams.token = token
    }

    fun attach() {
        when (windowTarget) {
            is ChatWindowTarget.InApp -> windows.addView(view, replyParams)
            is ChatWindowTarget.Overlay -> windowTarget.passiveContent.attachReplies(view, replyParams.width, replyParams.height)
        }
    }

    fun detach() = when (windowTarget) {
        is ChatWindowTarget.InApp -> windows.removeViewImmediate(view)
        is ChatWindowTarget.Overlay -> windowTarget.passiveContent.detachReplies(view)
    }

    fun applyPosition() = when (windowTarget) {
        is ChatWindowTarget.InApp -> windows.updateViewLayout(view, replyParams)
        is ChatWindowTarget.Overlay -> windowTarget.passiveContent.placeReplies(view, replyParams.y)
    }

    fun setContentVisible(visible: Boolean, attached: Boolean) {
        if (windowTarget is ChatWindowTarget.Overlay) {
            if (attached) windowTarget.passiveContent.showReplies(view, visible)
            return
        }
        val opacity = if (visible) passiveWindowOpacity else 0f
        if (replyParams.alpha == opacity) return
        replyParams.alpha = opacity
        if (attached) windows.updateViewLayout(view, replyParams)
    }

    fun setInAppWindowVisible(visible: Boolean) {
        if (windowTarget is ChatWindowTarget.InApp) view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    fun isHiddenForAutomation(): Boolean = when (windowTarget) {
        // 共享窗口上的指针仍可显示，只检查回复视图。
        is ChatWindowTarget.InApp -> view.windowVisibility != View.VISIBLE
        is ChatWindowTarget.Overlay -> view.visibility != View.VISIBLE
    }

    @Composable
    fun Content(state: FloatingChatState?, onVisibilityChanged: (Boolean) -> Unit) {
        val hasVisibleReplies = state?.replies?.visible?.isNotEmpty() == true
        SideEffect { onVisibilityChanged(hasVisibleReplies) }
        if (state != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                ReplyBubbleFeed(state.replies, state.config.colors,
                    Modifier.fillMaxWidth().padding(top = 24.dp))
            }
        }
    }
}
