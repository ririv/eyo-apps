package com.ririv.infinity.debug

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.floatingchat.NativeFloatingChatHost
import com.ririv.infinity.floatingchat.FloatingRowStatus
import com.ririv.infinity.viewportchrome.ViewportChromeCoordinator
import com.ririv.infinity.webui.AndroidAppTheme
import com.ririv.infinity.webui.FloatingAssistantPresentation
import com.ririv.infinity.webui.FloatingConversationStatuses
import com.ririv.infinity.webui.FloatingInteractionProjection
import com.ririv.infinity.webui.FloatingPendingInteraction
import com.ririv.infinity.webui.FloatingReplyStream
import com.ririv.infinity.webui.NativeAppServerClient
import com.ririv.infinity.webui.NativeThreadActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 调试包专用：复用原生浮窗和审批卡，不连接任何会话或执行环境。 */
class FloatingApprovalMockActivity : ComponentActivity() {
    private val thread = NativeAppServerClient.ThreadSummary("mock-floating", "Mock · 浮窗卡片", NativeThreadActivity.ACTIVE, false)
    private val recentDemoThreads = listOf(
        thread.copy(id = "mock-order-a", title = "会话 A", activity = NativeThreadActivity.IDLE),
        thread.copy(id = "mock-order-b", title = "会话 B", activity = NativeThreadActivity.IDLE),
        thread.copy(id = "mock-order-c", title = "会话 C", activity = NativeThreadActivity.IDLE),
        thread.copy(id = "mock-order-d", title = "会话 D", activity = NativeThreadActivity.IDLE),
    )
    private val conversationDemo = FloatingConversationStatuses().apply {
        val (terminalRoot, pendingRoot, unreadRoot, idleRoot) = recentDemoThreads
        update(FloatingConversationStatuses.Entry(terminalRoot, terminal = true, pendingRequest = false), selected = null)
        remember(pendingRoot)
        val child = pendingRoot.copy(id = "mock-order-child", parentThreadId = pendingRoot.id,
            activity = NativeThreadActivity.ACTIVE)
        update(FloatingConversationStatuses.Entry(child, terminal = false, pendingRequest = true), selected = null)
        remember(unreadRoot.copy(activity = NativeThreadActivity.ACTIVE))
        update(FloatingConversationStatuses.Entry(unreadRoot, terminal = false, pendingRequest = false), selected = null)
        remember(idleRoot)
    }
    private var choices = listOf(thread)
    private lateinit var windows: NativeFloatingChatHost
    private lateinit var presentation: FloatingAssistantPresentation
    private lateinit var projector: FloatingInteractionProjection
    private lateinit var status: TextView
    private lateinit var close: Button
    private lateinit var reorder: Button
    private var card: FloatingPendingInteraction? = null
    private var sequence = 0
    private var captionPreview: Job? = null
    private var panel = "composer"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val theme = AndroidAppTheme(this)
        presentation = FloatingAssistantPresentation(this, theme::palette, theme::commandPalette)
        projector = FloatingInteractionProjection(this)
        windows = NativeFloatingChatHost(
            context = this, chrome = ViewportChromeCoordinator(),
            passiveOverlay = PrimaryScreenPassiveOverlay(application), composer = {},
            emit = ::onFloatingEvent,
        )
        val root = FrameLayout(this)
        val gap = (16 * resources.displayMetrics.density).toInt()
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
            addView(TextView(context).apply { text = "原生浮窗卡片 Mock"; textSize = 22f })
            addView(TextView(context).apply { text = "点按钮打开卡片，不会执行命令、打开外链或修改真实会话。"; textSize = 14f })
            addView(Button(context).apply {
                text = "预览聊天字幕"
                setOnClickListener { previewCaptions() }
            })
            addView(Button(context).apply {
                text = "预览会话重排"
                setOnClickListener { previewConversationOrder() }
            })
            reorder = Button(context).apply {
                text = "将最后一条会话移到顶部"
                visibility = View.GONE
                setOnClickListener {
                    choices = listOf(choices.last()) + choices.dropLast(1)
                    render()
                }
            }.also(::addView)
            status = TextView(context).also(::addView)
            close = Button(context).apply {
                text = "关闭卡片"
                visibility = View.GONE
                setOnClickListener { dismissCard("已关闭卡片") }
            }.also(::addView)
            val list = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val scenariosByGroup = FloatingCardMock.entries.groupBy(FloatingCardMock::group)
                for (group in FloatingCardMockGroup.entries) {
                    addView(TextView(context).apply {
                        text = group.label
                        textSize = 14f
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(gap / 2, gap, gap / 2, gap / 4)
                        ViewCompat.setAccessibilityHeading(this, true)
                    })
                    for (scenario in scenariosByGroup.getValue(group)) {
                        addView(Button(context).apply {
                            text = scenario.label
                            contentDescription = "${group.label}：${scenario.label}"
                            isAllCaps = false
                            setOnClickListener { load(scenario) }
                        })
                    }
                }
            }
            addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        // 真机跨应用字幕验收使用空白背景，不让卡片示例文字与实际字幕重叠。
        if (intent.getStringExtra("scenario") != "CAPTION_BACKDROP") {
            root.addView(controls, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(root)
        windows.bindHost(root)
        root.post {
            if (isFinishing || isDestroyed) return@post
            openRequestedScenario()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (window.decorView.isAttachedToWindow) openRequestedScenario()
    }

    private fun openRequestedScenario() {
        val id = intent.getStringExtra("scenario") ?: return
        if (id == "CAPTION_BACKDROP") return
        if (id == "CAPTIONS" || id == "CAPTIONS_BURST") {
            previewCaptions(burst = id == "CAPTIONS_BURST")
            return
        }
        if (id == "CONVERSATION_ORDER") {
            previewConversationOrder()
            return
        }
        val scenario = FloatingCardMock.entries.firstOrNull { it.name == id }
        if (scenario == null) {
            status.text = "没有这个卡片场景"
            return
        }
        load(scenario)
    }

    private fun load(scenario: FloatingCardMock) {
        stopConversationOrderPreview()
        card = scenario.build("mock-${++sequence}", projector)
        panel = "composer"
        status.text = "当前卡片：${scenario.group.label} · ${scenario.label}"
        close.visibility = View.VISIBLE
        render()
    }

    private fun dismissCard(message: String) {
        stopConversationOrderPreview()
        card = null
        windows.handle(operation("hide"))
        close.visibility = View.GONE
        status.text = message
    }

    private fun previewCaptions(burst: Boolean = false) {
        stopConversationOrderPreview()
        captionPreview?.cancel()
        card = null
        panel = "icon"
        close.visibility = View.GONE
        status.text = "左侧：助手回复 · 右侧：你发的消息"
        render()
        val id = ++sequence
        windows.offerUserCaption(FloatingAssistantPresentation.surface, thread.id, "mock-user-$id",
            "帮我把今天的笔记整理一下。先找出待办事项，再给每一项安排优先级，按重要程度排个序。最后把整理后的结果分成适合今天完成和可以明天继续两组。")
        captionPreview = lifecycleScope.launch {
            val stream = FloatingReplyStream()
            val parts = if (burst) listOf("好", "，我先整理今天的**必做事项**。", "接着按优先级排个序。\n\n然后列出明天可以继续的任务。")
                else listOf("好，我先", "整理出今天的", "**必做事项**", "。接着按优先级", "排个序。")
            for (delta in parts) {
                delay(if (burst) 12L else 550L)
                val updates = stream.accept(JSONObject().put("method", "item/agentMessage/delta").put("params",
                    JSONObject().put("itemId", "mock-reply-$id").put("delta", delta)))
                if (updates.isNotEmpty()) windows.handle(operation("messages")
                    .put("threadId", thread.id).put("playback", "live").put("messages", JSONArray(updates)))
            }
            val last = stream.accept(JSONObject().put("method", "turn/completed").put("params", JSONObject()))
            windows.handle(operation("messages").put("threadId", thread.id).put("playback", "live")
                .put("messages", JSONArray(last)))
        }
    }

    private fun render() {
        val rowStatuses = conversationDemo.project()
        windows.handle(presentation.projection(thread, choices, panel, card?.projection) {
            rowStatuses[it.id] ?: FloatingRowStatus.NONE
        }
            .put("action", "configure").put("presentation", "workspace"))
    }

    private fun previewConversationOrder() {
        card = null
        choices = recentDemoThreads
        panel = "composer"
        close.visibility = View.VISIBLE
        reorder.visibility = View.VISIBLE
        status.text = "展开会话列表：A 有后台终端、B 的子会话待处理、C 未读、D 无状态。"
        render()
    }

    private fun stopConversationOrderPreview() {
        choices = listOf(thread)
        reorder.visibility = View.GONE
    }

    private fun onFloatingEvent(event: JSONObject) {
        when (event.getString("type")) {
            "panel" -> {
                panel = event.getString("panel")
                windows.handle(operation("complete").put("requestId", event.getLong("requestId")).put("accepted", true))
            }
            "interaction" -> {
                val active = checkNotNull(card).also { check(it.key == event.getString("key")) }
                val id = event.getString("actionId")
                val actions = active.projection.getJSONArray("actions")
                val action = (0 until actions.length()).map(actions::getJSONObject).single { it.getString("id") == id }
                val utility = id in active.authorizationUrls
                // 不显示表单值或执行回执；例如输入密码只用于验证界面。
                val message = if (utility) "Mock：已点击「${action.getString("label")}」，没有打开网页"
                    else "Mock：已选择「${action.getString("label")}」"
                windows.handle(operation("completeInteraction").put("replyId", event.getLong("replyId")))
                if (utility) status.text = message else {
                    try {
                        active.actions.getValue(id)(event.getJSONObject("values"))
                        dismissCard(message)
                    } catch (_: IllegalArgumentException) {
                        status.text = "Mock：请检查表单输入"
                    }
                }
            }
            "returnChat" -> finish()
            "newConversation" -> dismissCard("Mock：已请求打开新会话，没有创建真实会话")
            "selectConversation" -> {
                val selected = choices.single { it.id == event.getString("threadId") }
                status.text = "Mock：选择了「${selected.title}」，没有修改真实会话"
            }
        }
    }

    private fun operation(action: String) = JSONObject()
        .put("action", action).put("surfaceId", FloatingAssistantPresentation.surface)

    override fun onDestroy() {
        windows.bindHost(null)
        super.onDestroy()
    }
}
