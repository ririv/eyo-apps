package com.ririv.infinity.floatingchat

import android.content.Context
import android.widget.FrameLayout
import android.widget.Toast
import android.content.Intent
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.*
import org.json.JSONObject
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.viewportchrome.ViewportChromeCoordinator
import com.ririv.infinity.viewportchrome.ViewportChromeScope
import com.ririv.infinity.viewportchrome.ViewportChromeState
import com.ririv.infinity.viewportchrome.ViewportEditor

/** 只承载副屏与跨应用悬浮操作，不接管主会话正文或创建另一份会话。 */
class NativeFloatingChatHost(
    context: Context,
    internal val chrome: ViewportChromeCoordinator,
    private val passiveOverlay: PrimaryScreenPassiveOverlay,
    private val composer: @Composable () -> Unit,
    private val onExternalClosed: (ExternalCloseReason) -> Unit = {},
    private val emit: (JSONObject) -> Unit,
) {
    private val appContext = context.applicationContext
    enum class ExternalCloseReason { USER_DISMISSED, PRESENTATION_ENDED }

    internal var state: FloatingChatState? by mutableStateOf(null)
        private set
    private sealed interface Attachment {
        data object Detached : Attachment
        data class InApp(val windows: NativeChatWindows) : Attachment
        data class External(val windows: NativeChatWindows, val threadId: FloatingConversation) : Attachment
    }
    private var attachment: Attachment by mutableStateOf(Attachment.Detached)
    private val automationLock = kotlinx.coroutines.sync.Mutex()
    internal val external: NativeChatWindows?
        get() = (attachment as? Attachment.External)?.windows

    private var root: FrameLayout? = null
    private var workspaceParent: IBinder? = null
    private var nextMotion = 0L
    private val activities = mutableMapOf<FloatingConversation, ChatActivity>()

    fun bindHost(parent: FrameLayout?) {
        if (root === parent) return
        reset()
        root = parent
    }

    fun setWorkspaceWindowToken(token: IBinder?) {
        if (workspaceParent == token) return
        workspaceParent = token
        val current = attachment as? Attachment.InApp ?: return
        val parent = token ?: checkNotNull(requireActivity().window.decorView.windowToken)
        try {
            current.windows.moveToInAppParent(parent)
        } catch (error: WindowManager.BadTokenException) {
            // 跨进程窗口可能恰好在交接中被关闭；不能继续使用已失效的令牌。
            closeInApp()
            android.util.Log.w("NativeFloatingChatHost", "聊天浮窗的父窗口已退出", error)
        }
    }

    fun handle(params: JSONObject): JSONObject {
        when (params.getString("action")) {
            "configure" -> configure(FloatingConfig.parse(params).also {
                require(it.presentation == FloatingPresentation.WORKSPACE) { "网页只配置应用内副屏" }
            })
            "messages" -> {
                val current = state
                // 切会话复用同一浮窗 ID；迟到的旧会话字幕不能进入新会话的队列。
                if (current?.config?.id == params.getString("surfaceId") &&
                    current.config.thread == FloatingConversation.Thread(params.getString("threadId"))
                ) {
                    val items = params.getJSONArray("messages")
                    require(items.length() <= 64) { "单批气泡数量过多" }
                    val updates = (0 until items.length()).map { ReplyUpdate.parse(items.getJSONObject(it)) }
                    when (params.getString("playback")) {
                        "live" -> current.replies.applyLive(updates)
                        "replay" -> current.replies.enqueueReplay(updates.map {
                            val caption = (it as? ReplyUpdate.Write)?.caption
                            require(caption?.phase == ReplyPhase.COMPLETE) { "只能补播已完成的字幕" }
                            caption
                        })
                        else -> error("未知字幕播放方式")
                    }
                }
            }
            "hide" -> if (state?.config?.id == params.getString("surfaceId")) reset()
            "complete" -> {
                val current = state
                if (current?.config?.id == params.getString("surfaceId"))
                    complete(current, params.getLong("requestId"), params.getBoolean("accepted"))
            }
            "completeInteraction" -> {
                val current = state
                if (current?.config?.id == params.getString("surfaceId")) {
                    val reply = current.pendingReply as? FloatingReply.Awaiting
                    if (reply?.id == params.getLong("replyId")) current.pendingReply = FloatingReply.Idle
                }
            }
            "error" ->
                if (state?.config?.id == params.getString("surfaceId"))
                    Toast.makeText(
                            appContext,
                            params.getString("message"),
                            Toast.LENGTH_LONG,
                        )
                        .show()
            else -> error("未知原生浮窗动作")
        }
        return JSONObject()
    }

    private fun configure(config: FloatingConfig) {
        val current = state
        if (current != null && (current.config.id != config.id || current.config.thread != config.thread)) {
            val bound = attachment as? Attachment.External
            // 同一呈现内换会话只换状态和编辑器；重建窗口会闪烁、重启前台服务并丢失用户拖动位置。
            if (bound != null && current.config.id == config.id) {
                attachment = bound.copy(threadId = config.thread)
            } else { closeExternal(); closeInApp() }
            activities[current.config.thread] = current.activity
        }
        if (
            current == null ||
                current.config.id != config.id ||
                current.config.thread != config.thread
        ) {
            val previousActivity = activities[config.thread] ?: ChatActivity.IDLE
            state =
                FloatingChatState(
                        config,
                        // 未关注的时段不能靠旧 RUNNING 推导出新未读；先等引擎的当前状态。
                        if (config.presentation == FloatingPresentation.ASSISTANT &&
                            previousActivity == ChatActivity.RUNNING) ChatActivity.IDLE else previousActivity,
                    )
        } else {
            updateConfig(current, config)
            if (current.pending == PendingPanel.Idle && current.panel != config.panel)
                current.panel = config.panel
        }
        val active = checkNotNull(state)
        when (config.presentation) {
            FloatingPresentation.WORKSPACE -> {
                updateActivity(active, config.running)
                if (attachment == Attachment.Detached) {
                    val activity = requireActivity()
                    val parent = workspaceParent ?: checkNotNull(activity.window.decorView.windowToken)
                    val windows = NativeChatWindows(activity, this, composer, ChatWindowTarget.InApp(activity, parent))
                    attachment = Attachment.InApp(windows)
                    try { windows.show() } catch (error: Exception) {
                        attachment = Attachment.Detached
                        windows.close()
                        throw error
                    }
                }
            }
            FloatingPresentation.ASSISTANT -> closeInApp()
        }
    }

    /** An older screen or thread may not overwrite the pending interaction of the visible panel. */
    fun updateWorkspaceAttention(surface: String, thread: String, value: JSONObject) {
        val current = state?.takeIf {
            it.config.presentation == FloatingPresentation.WORKSPACE &&
                it.config.id == surface && it.config.thread == FloatingConversation.Thread(thread)
        } ?: return
        updateConfig(current, current.config.copy(attention = FloatingAttention.parse(value)))
    }

    private fun updateConfig(current: FloatingChatState, config: FloatingConfig) {
        val oldWaiting = current.config.attention as? FloatingAttention.Waiting
        val nextWaiting = config.attention as? FloatingAttention.Waiting
        if (oldWaiting != null && oldWaiting.key != nextWaiting?.key) {
            current.pendingReply = FloatingReply.Idle
            onComposerSubmissionAccepted()
        }
        current.config = config
    }

    fun presentExternal(projection: JSONObject, mainVisible: Boolean, serviceAlreadyStarted: Boolean) {
        val config = FloatingConfig.parse(projection)
        require(config.presentation == FloatingPresentation.ASSISTANT)
        configure(config)
        if (external == null) openExternal(config.thread, mainVisible, serviceAlreadyStarted)
    }

    fun setMainVisible(visible: Boolean) {
        val windows = external ?: return
        if (visible) windows.hide(NativeChatWindows.HideReason.APP_FOREGROUND)
        else windows.unhide(NativeChatWindows.HideReason.APP_FOREGROUND)
    }

    fun offerExternalReplies(thread: FloatingConversation.Thread, items: List<JSONObject>) {
        val current = state ?: return
        if (externalConversation() == thread && current.config.thread == thread) {
            current.replies.applyLive(items.map(ReplyUpdate::parse))
        }
    }

    /** Adds accepted user text only to the currently bound floating conversation. */
    fun offerUserCaption(surface: String, thread: String, itemId: String, text: String) {
        val current = state ?: return
        if (attachment == Attachment.Detached || current.config.id != surface ||
            current.config.thread != FloatingConversation.Thread(thread)) return
        current.replies.showUserCaption(UserCaption("user:$itemId", text))
    }

    fun updateExternalActivity(thread: FloatingConversation.Thread, running: Boolean) {
        val current = state ?: return
        // 切换窗口目标时拒绝前一个会话已经排进主线程的通知。
        if (current.config.thread == thread && externalConversation() == thread) {
            updateActivity(current, running)
        }
    }

    fun markExternalActivityUnavailable(thread: FloatingConversation.Thread) {
        val current = state ?: return
        if (current.config.thread == thread && externalConversation() == thread) {
            // 状态断开不等于回复已经结束，不触发未读。
            if (current.activity == ChatActivity.RUNNING) current.activity = ChatActivity.IDLE
            activities[thread] = current.activity
        }
    }

    private fun updateActivity(current: FloatingChatState, running: Boolean) {
        current.activity = updateChatActivity(
            current.activity, running, current.reading && current.visiblePanel != ChatPanel.ICON,
        )
        activities[current.config.thread] = current.activity
    }

    private fun requireActivity(): android.app.Activity {
        var context: android.content.Context = checkNotNull(root).context
        while (context is android.content.ContextWrapper && context !is android.app.Activity) context = context.baseContext
        return context as? android.app.Activity ?: error("原生聊天窗口需要 Activity 宿主")
    }

    private fun closeInApp() {
        val current = attachment as? Attachment.InApp ?: return
        attachment = Attachment.Detached
        current.windows.close()
    }

    fun onIme(bottom: Int) {
        chrome.onIme(bottom)
    }

    fun onComposerFocus(focused: Boolean) {
        state?.takeIf { external == null }?.let { current ->
            (current.config.thread as? FloatingConversation.Thread)?.let {
                chrome.focus(ViewportChromeScope(it.id), ViewportEditor.MESSAGE, focused)
            }
        }
        if (focused) state?.takeIf { it.panel != ChatPanel.ICON }?.let(::read)
    }

    fun onComposerSubmissionAccepted() {
        when (val current = attachment) {
            Attachment.Detached -> Unit
            is Attachment.InApp -> current.windows.dismissComposerIme()
            is Attachment.External -> current.windows.dismissComposerIme()
        }
    }

    internal fun revealChat(state: FloatingChatState) {
        (state.config.thread as? FloatingConversation.Thread)?.let {
            chrome.focus(ViewportChromeScope(it.id), ViewportEditor.ADDRESS, false)
        }
        requestPanel(state, ChatPanel.COMPOSER)
    }

    internal fun read(state: FloatingChatState) {
        state.reading = true
        if (state.activity == ChatActivity.UNREAD) {
            state.activity = ChatActivity.IDLE
            activities[state.config.thread] = state.activity
        }
    }

    internal fun requestPanel(
        state: FloatingChatState,
        panel: ChatPanel,
    ) {
        if (state.pending != PendingPanel.Idle) return
        if (panel == state.panel) return
        val request = PendingPanel.Awaiting(++nextMotion, state.panel)
        state.pending = request
        state.panel = panel
        if (panel == ChatPanel.ICON) state.reading = false else read(state)
        event(state, "panel", JSONObject().put("requestId", request.id).put("panel", panelName(panel)))
    }

    private fun complete(state: FloatingChatState, id: Long, accepted: Boolean) {
        val pending = state.pending as? PendingPanel.Awaiting ?: return
        if (pending.id != id) return
        state.pending = PendingPanel.Idle
        if (!accepted) {
            state.panel = pending.previous
        }
    }

    internal fun returnChat(state: FloatingChatState) {
        event(state, "returnChat")
    }

    internal fun respondInteraction(state: FloatingChatState, key: String, actionId: String, values: JSONObject) {
        val waiting = state.config.attention as? FloatingAttention.Waiting
        if (this.state !== state || waiting?.key != key || state.pendingReply != FloatingReply.Idle ||
            waiting.actions.none { it.id == actionId }) return
        val reply = FloatingReply.Awaiting(++nextMotion, key)
        state.pendingReply = reply
        event(state, "interaction", JSONObject().put("key", key).put("replyId", reply.id)
            .put("actionId", actionId).put("values", values))
    }

    private fun event(state: FloatingChatState, type: String, params: JSONObject = JSONObject()) {
        if (this.state === state) emit(params.put("surfaceId", state.config.id).put("type", type))
    }

    fun reset() {
        closeExternal()
        closeInApp()
        state?.let {
            activities[it.config.thread] = it.activity
        }
        state = null
    }

    fun resetExternal() {
        // 跨应用助手的关闭只清理自身；此时可能仍附着应用内的副屏窗口。
        if (attachment is Attachment.InApp) return
        if (attachment is Attachment.External || state?.config?.presentation == FloatingPresentation.ASSISTANT) {
            reset()
        }
    }

    fun requireExternalPermission() {
        check(canDisplayExternal()) { "请先由用户允许 Eyo 显示在其它应用上层" }
    }

    fun canDisplayExternal(): Boolean = Settings.canDrawOverlays(appContext)

    fun externalFor(threadId: FloatingConversation): Boolean {
        val current = attachment as? Attachment.External ?: return false
        check(current.threadId == threadId) { "悬浮助手已绑定其它会话，请由用户切换" }
        return true
    }

    fun externalConversation(): FloatingConversation? = (attachment as? Attachment.External)?.threadId

    private fun openExternal(threadId: FloatingConversation, mainVisible: Boolean, serviceAlreadyStarted: Boolean) {
        requireExternalPermission()
        state?.chrome = ViewportChromeState.Inactive
        check(state?.config?.thread == threadId) { "原生悬浮界面尚未绑定目标会话" }
        closeInApp()
        val windows = NativeChatWindows(appContext, this, composer, ChatWindowTarget.Overlay(passiveOverlay))
        try {
            attachment = Attachment.External(windows, threadId)
            FloatingChatService.onStopped = { closeExternal(stopService = false, reason = ExternalCloseReason.USER_DISMISSED) }
            windows.show()
            if (mainVisible) windows.hide(NativeChatWindows.HideReason.APP_FOREGROUND)
            if (!serviceAlreadyStarted) appContext.startForegroundService(Intent(appContext, FloatingChatService::class.java))
        } catch (error: Exception) {
            if (external == null) windows.close() else closeExternal()
            throw error
        }
    }

    internal fun dismissExternal() {
        if (attachment is Attachment.InApp) state?.let { event(it, "returnChat") }
        else closeExternal(reason = ExternalCloseReason.USER_DISMISSED)
    }

    internal fun selectConversation(state: FloatingChatState, threadId: String) {
        event(state, "selectConversation", JSONObject().put("threadId", threadId))
    }

    internal fun newConversation(state: FloatingChatState) {
        event(state, "newConversation")
    }

    internal fun conversationPickerOpened(state: FloatingChatState) {
        if (attachment is Attachment.External) event(state, "conversationPickerOpened")
    }

    private fun closeExternal(stopService: Boolean = true, reason: ExternalCloseReason = ExternalCloseReason.PRESENTATION_ENDED) {
        val previous = attachment as? Attachment.External ?: return
        attachment = Attachment.Detached
        state?.let { activities[it.config.thread] = it.activity }
        state = null
        previous.windows.close()
        FloatingChatService.onStopped = null
        if (stopService) appContext.stopService(Intent(appContext, FloatingChatService::class.java))
        onExternalClosed(reason)
    }

    /** Serializes primary-screen operations and only clears obstructing windows. */
    suspend fun <Prepared, T> withScreenOperation(
        beforeFrames: () -> Unit,
        afterRestore: () -> Unit,
        prepare: suspend () -> Prepared,
        requiresClearance: (Prepared, TouchObstructionQuery) -> Boolean,
        perform: suspend (Prepared) -> T,
    ): T {
        check(automationLock.tryLock()) { "手机主屏正在执行另一项操作" }
        try {
            val operation = prepare()
            var restore: (() -> Unit)? = null
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    val current = attachment as? Attachment.External
                    // 只有手势需要测量可触摸区域；布局未稳定不能影响只读操作。
                    val clear = requiresClearance(operation) { intersects ->
                        current?.windows?.touchObstructions()?.mayBlock(intersects) == true
                    }
                    if (!clear) return@withContext
                    restore = afterRestore
                    beforeFrames()
                    val suspended = current?.windows?.suspendForAutomation()
                    restore = { try { suspended?.close() } finally { afterRestore() } }
                    repeat(2) {
                        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
                            val choreographer = android.view.Choreographer.getInstance()
                            val callback = android.view.Choreographer.FrameCallback { if (continuation.isActive) continuation.resumeWith(Result.success(Unit)) }
                            choreographer.postFrameCallback(callback)
                            continuation.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
                        }
                    }
                    current?.windows?.requireAutomationHidden()
                }
                return perform(operation)
            } finally {
                restore?.let { resume ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.Main.immediate) {
                        resume()
                    }
                }
            }
        } finally { automationLock.unlock() }
    }

    fun close() {
        reset()
    }

    private fun panelName(panel: ChatPanel) =
        when (panel) {
            ChatPanel.ICON -> "icon"
            ChatPanel.COMPOSER -> "composer"
            ChatPanel.CURRENT_TURN -> "currentTurn"
        }
}
