package com.ririv.infinity.webui

import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.ririv.infinity.MainActivity
import com.ririv.infinity.R
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.floatingchat.FloatingChatService
import com.ririv.infinity.floatingchat.FloatingConversation
import com.ririv.infinity.floatingchat.FloatingRowStatus
import com.ririv.infinity.floatingchat.NativeFloatingChatHost
import com.ririv.infinity.nativecomposer.NativeComposerHost
import com.ririv.infinity.nativecomposer.NativeDraftSurface
import com.ririv.infinity.viewportchrome.ViewportChromeCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 跨应用助手的窗口与会话属于应用进程，不绑定任何 Activity 或网页端口。 */
internal class ProcessFloatingAssistant(
    private val context: Context,
    passiveOverlay: PrimaryScreenPassiveOverlay,
    private val engine: AndroidAgentHost,
    private val interactions: FloatingConversationInteractions,
    appTheme: AndroidAppTheme,
    private val backgroundMain: () -> Unit,
    private val notifyWeb: (JSONObject) -> Unit,
    private val displayedConversation: DisplayedConversation,
) {
    private sealed interface Selection {
        data object Unselected : Selection
        data class Bound(
            val thread: NativeAppServerClient.ThreadSummary,
            val pending: FloatingConversationInteractions.Pending? = null,
        ) : Selection
    }

    private enum class Preference(val wireName: String) { AUTOMATIC("automatic"), ENABLED("enabled"), DISABLED("disabled") }
    private val prefs = context.getSharedPreferences("floating-assistant", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val operations = Mutex()
    private val actions = Mutex()
    private val presentation = FloatingAssistantPresentation(context, appTheme::palette, appTheme::commandPalette)
    private var selection: Selection = Selection.Unselected
    private var choices: List<NativeAppServerClient.ThreadSummary> = emptyList()
    private val overview = FloatingConversationOverview(engine.nativeClient)
    private val overviewUpdates = Mutex()
    private var terminalPolling: Job? = null
    private var panel = "icon"
    private var mainVisible = false
    private var observer: Job? = null
    private var interactionObserver: Job? = null
    private var activityObserver: Job? = null
    private var widgetOpening: Job? = null
    private var editorThread: String? = null
    private val client get() = engine.nativeClient

    private val composer: NativeComposerHost by lazy {
        NativeComposerHost(
            context = context,
            draftSurface = NativeDraftSurface.FLOATING_ASSISTANT,
            onPersistenceFailure = ::report,
            onFocusChanged = { windows.onComposerFocus(it) },
            onCompactSubmissionAccepted = { windows.onComposerSubmissionAccepted() },
            emit = ::composerEvent,
        )
    }
    val windows: NativeFloatingChatHost by lazy {
        NativeFloatingChatHost(
            context = context,
            chrome = ViewportChromeCoordinator(),
            passiveOverlay = passiveOverlay,
            composer = { composer.CompactContent() },
            onExternalClosed = { reason ->
                observer?.cancel()
                interactionObserver?.cancel()
                activityObserver?.cancel()
                observer = null
                interactionObserver = null
                activityObserver = null
                terminalPolling?.cancel()
                terminalPolling = null
                selection = Selection.Unselected
                editorThread = null
                composer.detach()
                if (reason == NativeFloatingChatHost.ExternalCloseReason.USER_DISMISSED) save(Preference.DISABLED)
            },
            emit = ::windowEvent,
        )
    }

    init {
        scope.launch {
            engine.conversationEvents.followOverview().collect { event ->
                refreshOverview {
                    overview.observe(event, ::displayedThreadId)
                    if (event.getString("method") in setOf("thread/archived", "thread/deleted")) {
                        val id = event.getJSONObject("params").getString("threadId")
                        choices = choices.filterNot { it.id == id }
                    }
                    true
                }
            }
        }
    }

    fun availability(): JSONObject = JSONObject()
        .put("enabled", preference() != Preference.DISABLED)
        .put("permissionGranted", windows.canDisplayExternal())

    fun publishPreference() = notifyWeb(availability().put("action", "preference"))

    fun themeChanged() {
        if (windows.externalConversation() == null) return
        updateEditor(current()?.thread)
        render()
    }

    fun setMainVisible(visible: Boolean) {
        mainVisible = visible
        if (visible || windows.externalConversation() == displayedConversation.snapshot.conversation) {
            windows.setMainVisible(visible)
        } else if (windows.externalConversation() != null) {
            // 先完成重绑再露出窗口，避免退到桌面时闪出上一条会话。
            launchAction { onMain { bindDisplayedConversation() } }
        }
    }

    suspend fun readConversation() = onMain { displayedConversation.snapshot }

    suspend fun selectFromWeb(conversation: FloatingConversation) = onMain {
        val selected = displayedConversation.select(conversation)
        (conversation as? FloatingConversation.Thread)?.let { overview.statuses.read(it.id) }
        if (!mainVisible) launchAction { onMain { bindDisplayedConversation() } }
        selected
    }

    private suspend fun bindDisplayedConversation() {
        if (mainVisible || windows.externalConversation() == null) return
        val target = displayedConversation.snapshot.conversation
        if (windows.externalConversation() != target) {
            windows.setMainVisible(true)
            open(target, panel)
        }
        windows.setMainVisible(mainVisible)
    }

    suspend fun enable() = onMain {
        open(displayedConversation.snapshot.conversation, "icon")
    }

    suspend fun restore() = onMain {
        if (preference() == Preference.ENABLED && windows.canDisplayExternal() && windows.externalConversation() == null) {
            open(displayedConversation.snapshot.conversation, "icon")
        }
    }

    suspend fun selectConversation(thread: String) = onMain {
        val target = FloatingConversation.Thread(thread)
        // 会话加载成功后才发布；失败保留上一条会话。
        open(target, "composer")
        val previous = displayedConversation.snapshot
        val selected = displayedConversation.select(target)
        overview.statuses.read(thread)
        render()
        if (selected != previous) {
            notifyWeb(FloatingAssistantRpc.selection(selected).put("action", "conversationChanged"))
        }
    }

    suspend fun disable() = onMain {
        save(Preference.DISABLED)
        windows.resetExternal()
    }

    suspend fun ensureForAutomation() = onMain {
        if (preference() != Preference.DISABLED && windows.canDisplayExternal()) {
            // 主屏工具可以请求显示助手，但后台任务不能替用户切换会话。
            open(displayedConversation.snapshot.conversation, "icon")
            if (mainVisible) backgroundMain()
        }
    }

    fun openFromWidget() {
        if (widgetOpening?.isActive == true) return
        widgetOpening = scope.launch {
            try {
                operations.withLock {
                    if (!windows.canDisplayExternal()) {
                        Toast.makeText(context, R.string.floating_widget_permission, Toast.LENGTH_LONG).show()
                        context.stopService(Intent(context, FloatingChatService::class.java))
                        return@withLock
                    }
                    open(displayedConversation.snapshot.conversation, "icon", fromWidget = true)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                report(error)
                if (windows.externalConversation() == null) context.stopService(Intent(context, FloatingChatService::class.java))
            }
        }
    }

    fun onServiceStopped() {
        widgetOpening?.cancel()
    }

    private suspend fun <T> onMain(action: suspend () -> T): T =
        withContext(Dispatchers.Main.immediate) { operations.withLock { action() } }

    private suspend fun open(conversation: FloatingConversation, targetPanel: String, fromWidget: Boolean = false) {
        windows.requireExternalPermission()
        if (windows.externalConversation() == conversation) {
            if (targetPanel == "composer") {
                panel = targetPanel
                render()
            }
            return
        }
        client.attach()
        val available = client.listRecentThreads().filter { it.parentThreadId == null }
        available.forEach(overview.statuses::remember)
        val selected = when (conversation) {
            FloatingConversation.Unselected -> null
            is FloatingConversation.Thread -> client.resumeThread(conversation.id)
        }
        val next = selected?.let { Selection.Bound(it, interactions.read(it.id)) } ?: Selection.Unselected
        val projection = project(next, available, targetPanel)
        windows.presentExternal(projection, mainVisible, serviceAlreadyStarted = fromWidget)
        selection = next
        choices = available
        panel = targetPanel
        updateEditor(selected)
        watch(selected)
        if (preference() != Preference.ENABLED) save(Preference.ENABLED)
    }

    private fun watch(thread: NativeAppServerClient.ThreadSummary?) {
        observer?.cancel()
        interactionObserver?.cancel()
        activityObserver?.cancel()
        observer = null
        interactionObserver = null
        activityObserver = null
        if (thread == null) return
        val id = FloatingConversation.Thread(thread.id)
        val subtitles = FloatingReplyStream()
        observer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.conversationEvents.follow(thread.id).collect { event ->
                if (current()?.thread?.id != thread.id) return@collect
                try {
                    FloatingUserCaption.fromEvent(event)?.let {
                        windows.offerUserCaption(FloatingAssistantPresentation.surface, thread.id, it.itemId, it.text)
                    }
                    val updates = withContext(Dispatchers.Default) { subtitles.accept(event) }
                    if (updates.isNotEmpty()) windows.offerExternalReplies(id, updates)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "native assistant event failed type=${error.javaClass.simpleName}")
                }
            }
        }
        interactionObserver = scope.launch {
            interactions.watch(thread.id, ::report).collect { pending ->
                val active = current()?.takeIf { it.thread.id == thread.id } ?: return@collect
                selection = active.copy(pending = pending)
                render()
            }
        }
        activityObserver = scope.launch {
            engine.conversationActivity.follow(thread.id).collect { activity ->
                val active = current()?.takeIf { it.thread.id == thread.id } ?: return@collect
                selection = active.copy(thread = active.thread.copy(activity = activity))
                when (activity) {
                    NativeThreadActivity.ACTIVE -> windows.updateExternalActivity(id, running = true)
                    NativeThreadActivity.IDLE -> windows.updateExternalActivity(id, running = false)
                    else -> windows.markExternalActivityUnavailable(id)
                }
                updateEditor(current()?.thread)
            }
        }
    }

    private fun composerEvent(event: JSONObject) {
        if (event.optString("type") != "action") return
        val thread = current()?.thread?.id ?: return
        val editor = FloatingAssistantPresentation.editorId(thread)
        if (event.optString("editorId") != editor) return
        launchAction {
            if (!actions.tryLock()) return@launchAction
            try {
                if (current()?.thread?.id != thread) return@launchAction
                updateEditor(current()?.thread)
                when (event.getString("actionId")) {
                    "stop" -> client.interrupt(thread)
                    "send" -> {
                        val snapshot = composer.handle(JSONObject().put("action", "begin").put("editorId", editor))
                        var accepted = false
                        try {
                            client.submitText(thread, snapshot.getJSONObject("content").getString("text"))
                            accepted = true
                        } finally {
                            composer.handle(JSONObject().put("action", "finish")
                                .put("submissionId", snapshot.getLong("submissionId")).put("accepted", accepted))
                        }
                    }
                    else -> error("未知悬浮输入操作")
                }
            } finally {
                actions.unlock()
                updateEditor(current()?.thread)
            }
        }
    }

    private fun windowEvent(event: JSONObject) {
        when (event.getString("type")) {
            "panel" -> {
                panel = event.getString("panel")
                windows.handle(JSONObject().put("action", "complete").put("surfaceId", FloatingAssistantPresentation.surface)
                    .put("requestId", event.getLong("requestId")).put("accepted", true))
            }
            "selectConversation" -> launchAction { selectConversation(event.getString("threadId")) }
            "newConversation" -> launchAction { openNewConversation() }
            "conversationPickerOpened" -> launchAction { refreshConversationChoices() }
            "returnChat" -> launchAction { returnToMain() }
            "interaction" -> launchAction { answer(event) }
        }
    }

    private suspend fun refreshConversationChoices() = refreshOverview {
        if (windows.externalConversation() == null) return@refreshOverview false
        val latest = client.listRecentThreads().filter { it.parentThreadId == null }
        if (windows.externalConversation() == null) return@refreshOverview false
        latest.forEach(overview.statuses::remember)
        choices = latest
        render()
        overview.refreshLoaded(latest, ::displayedThreadId)
        true
    }

    private fun displayedThreadId(): String? =
        (displayedConversation.snapshot.conversation as? FloatingConversation.Thread)?.id

    private suspend fun refreshOverview(read: suspend () -> Boolean) {
        // 列表读取不能占用会话选择、发送或审批使用的 operations 锁。
        overviewUpdates.withLock {
            try {
                if (read()) render()
                updateTerminalPolling()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "native conversation list status failed type=${error.javaClass.simpleName}")
            }
        }
    }

    private fun updateTerminalPolling() {
        if (terminalPolling?.isActive == true || windows.externalConversation() == null ||
            overview.statuses.terminalIds().isEmpty()) return
        terminalPolling = scope.launch {
            // 终端自然退出不保证有通知。只在发现运行中的终端后短轮询，清空即停。
            while (windows.externalConversation() != null && overview.statuses.terminalIds().isNotEmpty()) {
                delay(2_000)
                refreshOverview { overview.refreshKnownTerminals(::displayedThreadId) }
            }
        }
    }

    private suspend fun answer(event: JSONObject) {
        val replyId = event.getLong("replyId")
        try {
            val selected = current() ?: return
            val targetKey = event.getString("key")
            val values = event.getJSONObject("values")
            fun isCurrent(): Boolean = current()?.let {
                it.thread.id == selected.thread.id && it.pending?.card?.key == targetKey
            } == true
            val reply = interactions.reply(selected.thread.id, targetKey, event.getString("actionId"), values, ::isCurrent)
            if (reply == FloatingConversationInteractions.Reply.FILE_FEEDBACK && current()?.thread?.id == selected.thread.id) {
                // 答复已提交；后台窗口保留当前会话和输入入口。
                panel = "composer"
                render()
            }
        } finally {
            windows.handle(JSONObject().put("action", "completeInteraction")
                .put("surfaceId", FloatingAssistantPresentation.surface).put("replyId", replyId))
        }
    }

    private suspend fun openNewConversation() = onMain {
        if (windows.externalConversation() == null) return@onMain
        // 记录空白会话选择后再唤起主界面，冷启动也不会恢复成旧会话。
        displayedConversation.select(FloatingConversation.Unselected)
        returnToMain()
    }

    private fun returnToMain() {
        // 窗口仍可见时启动主界面；Activity 生命周期在上屏后隐藏小猫。
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        notifyWeb(FloatingAssistantRpc.selection(displayedConversation.snapshot).put("action", "showConversation"))
        panel = "icon"
        render()
    }

    private fun project(selected: Selection, choices: List<NativeAppServerClient.ThreadSummary>, panel: String): JSONObject {
        val bound = selected as? Selection.Bound
        val rows = overview.statuses.project()
        return presentation.projection(bound?.thread, choices, panel, bound?.pending?.card?.projection) { thread ->
            rows[thread.id] ?: FloatingRowStatus.NONE
        }
    }

    private fun render() {
        if (windows.externalConversation() != null) {
            windows.presentExternal(project(selection, choices, panel), mainVisible, serviceAlreadyStarted = true)
        }
    }

    private fun updateEditor(thread: NativeAppServerClient.ThreadSummary?) {
        if (thread == null || !thread.acceptsInput) {
            if (editorThread != null) composer.detach()
            editorThread = null
        } else {
            val params = presentation.composer(thread, busy = actions.isLocked)
            composer.handle(params.put("action", if (editorThread == thread.id) "configure" else "open"))
            editorThread = thread.id
        }
    }

    private fun current() = selection as? Selection.Bound

    private fun preference(): Preference {
        val raw = prefs.getString("selection", null) ?: return Preference.AUTOMATIC
        val type = JSONObject(raw).getString("type")
        return Preference.entries.first { it.wireName == type }
    }

    private fun save(value: Preference) {
        check(prefs.edit().putString("selection", JSONObject().put("type", value.wireName).toString()).commit())
        publishPreference()
    }

    private fun launchAction(run: suspend () -> Unit) {
        scope.launch {
            try {
                run()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                report(error)
            }
        }
    }

    private fun report(error: Throwable) {
        Log.w(TAG, "native assistant action failed type=${error.javaClass.simpleName}")
        Toast.makeText(context, R.string.floating_assistant_native_error, Toast.LENGTH_SHORT).show()
    }

    private companion object { const val TAG = "ProcessFloatingAssistant" }
}
