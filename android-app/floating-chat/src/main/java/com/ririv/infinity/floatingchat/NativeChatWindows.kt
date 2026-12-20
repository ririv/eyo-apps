package com.ririv.infinity.floatingchat

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.view.*
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import android.animation.ValueAnimator
import android.view.animation.OvershootInterpolator
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.nativecomposer.NativeControlButton
import com.ririv.infinity.nativecomposer.NativeIcon
import kotlin.math.abs
import kotlin.math.roundToInt

/** 交互窗口只占实际控件边界；回复窗口不可触摸，绝不接收后重新注入用户输入。 */
internal sealed interface ChatWindowTarget {
    data class InApp(val activity: android.app.Activity, val token: IBinder) : ChatWindowTarget
    data class Overlay(val passiveContent: PrimaryScreenPassiveOverlay) : ChatWindowTarget
}

internal class NativeChatWindows(
    context: Context,
    private val host: NativeFloatingChatHost,
    private val composer: @Composable () -> Unit,
    private val windowTarget: ChatWindowTarget,
) : AutoCloseable {
    // 悬浮窗口的 Context 会随窗口边界更新，屏幕尺寸必须取应用显示配置，不能取小气泡的窗口宽度。
    private val screenResources = context.applicationContext.resources
    private val context = if (windowTarget is ChatWindowTarget.InApp) windowTarget.activity else if (Build.VERSION.SDK_INT >= 30)
        context.createDisplayContext(checkNotNull(context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY))).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        else context
    private val windows = this.context.getSystemService(WindowManager::class.java)
    private val windowType = when (windowTarget) {
        is ChatWindowTarget.InApp -> WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
        is ChatWindowTarget.Overlay -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    }
    private var inAppParent = (windowTarget as? ChatWindowTarget.InApp)?.token

    private fun WindowManager.LayoutParams.forTarget() = apply {
        if (windowTarget is ChatWindowTarget.InApp) token = checkNotNull(inAppParent)
    }
    private val density = context.resources.displayMetrics.density
    private val content = FloatingChatWindowContent(this.context, onBack = ::viewing)
    private val controls: FrameLayout = object : FrameLayout(this.context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // 头部只有按钮与拖动，不需要取得焦点；点到搜索框或输入栏才进入编辑。
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                host.state?.visiblePanel != ChatPanel.ICON && event.y >= FLOATING_CHAT_HEADER_HEIGHT_DP * density) editing()
            return super.dispatchTouchEvent(event)
        }
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                // 输入法在按下时已开始收起；此时交出焦点会中断收起动画，由动画结束再退出编辑。
                if (ime.isHandlingBack) hideIme() else viewing()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        // 以顶边为锚：内容变高时向下展开，不让整张卡片上下跳动；贴底后由夹取改为向上展开。
        // 在测量阶段就改好位置，新高度与新位置随同一次 relayout 提交；等布局回调再改会先按旧位置
        // 画出新高度（向上长出一截），下一帧才跳回，表现为闪一下。
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val height = measuredHeight
            if (!attached || span != null || height == measured) return
            if (measured > 0) dragBottom -= height - measured
            measured = height
            position(height)
        }
    }
    private var measured = 0
    // 卡片展开收起动画期间，窗口临时铺满可上下移动的范围，卡片在窗口内逐帧定位，动画结束再贴合内容。
    // 逐帧改窗口高度每帧都要等一轮 relayout，实际只有几帧且会抖动。span 为顶边锚定下不变的
    // dragBottom + 卡片高度；null 表示窗口贴合内容。
    private var span: Int? = null
    private var cardHeight = 0
    private val controlParams = params(touchable = true)
    private val passiveWindowOpacity = if (Build.VERSION.SDK_INT >= 31)
        this.context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch else .8f
    private var dragBottom = 0
    // 气泡与卡片分开记录横向位置：卡片始终居中，气泡记住吸附的边；null 表示首次出现，贴右边。
    private var bubbleX: Int? = null
    private var snapping: ValueAnimator? = null
    private var attached = false
    private val touchAreas = FloatingTouchAreaTracker()

    private val auxiliary = FloatingChatAuxiliaryWindow(
        this.context, windows, windowType, density, passiveWindowOpacity,
        forTarget = { it.forTarget() },
        isAttached = { attached },
        onTouchGeometryChanged = touchAreas::changed,
    )
    private val replyWindow = FloatingChatReplyWindow(
        this.context, windows, windowTarget, params(touchable = false), density, passiveWindowOpacity,
    )

    private val ime = FloatingChatIme(
        controls,
        windows,
        onPositionChanged = { position() },
        onExitEditing = ::viewing,
    )
    private val panelTransition = FloatingChatPanelTransition(
        controls = controls,
        layout = controlParams,
        density = density,
        isHidden = { hiddenBy.isNotEmpty() },
        isBubble = { host.state?.visiblePanel == ChatPanel.ICON },
        onTouchGeometryChanged = touchAreas::changed,
    )

    fun touchObstructions(): FloatingTouchAreas = touchAreas.snapshot(controls to controlParams, auxiliary.view to auxiliary.params)

    private fun updateControlsLayout() {
        touchAreas.changed()
        windows.updateViewLayout(controls, controlParams)
    }

    private fun params(touchable: Boolean) = WindowManager.LayoutParams(
        if (touchable) ((context.resources.displayMetrics.widthPixels / density - 24).coerceAtMost(768f) * density).roundToInt()
        else (context.resources.displayMetrics.widthPixels - 32 * density).roundToInt(),
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            if (touchable) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).forTarget().apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        // 位置完全由 position() 驱动；系统的窗口移动动画会让形态切换时先停在旧位置再跳过去。
        if (Build.VERSION.SDK_INT >= 33) setCanPlayMoveAnimation(false)
        // 键盘不交给窗口管理器避让：那会无条件整体抬高键盘高度。改由 position() 只在被遮挡时抬到刚好露出。
        if (Build.VERSION.SDK_INT >= 30) {
            fitInsetsTypes = android.view.WindowInsets.Type.systemBars()
            isFitInsetsIgnoringVisibility = false
        }
    }

    fun show() {
        content.mount(controls) { Controls() }
        content.mount(replyWindow.view) { replyWindow.Content(host.state, ::updateReplyVisibility) }
        ime.bindInsets()
        controls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            position()
            panelTransition.onLayoutChanged()
        }
        ime.bindAnimation()
        auxiliary.bindKeyboardDismiss(::hideIme)
        // 辅助窗始终在回复与卡片下方；收键盘模式只接收卡片外、不在键盘上的触摸。
        content.mount(auxiliary.view) { auxiliary.CloseTarget() }
        attachWindows()
    }

    fun moveToInAppParent(parent: IBinder) {
        check(windowTarget is ChatWindowTarget.InApp)
        if (inAppParent == parent) return
        // 换宿主时留下同一组 View、草稿和拖动位置，但不要自动把输入法焦点带到新窗口。
        if (controls.hasWindowFocus()) ime.hide()
        viewing()
        detachWindows()
        inAppParent = parent
        controlParams.forTarget()
        auxiliary.params.forTarget()
        replyWindow.setInAppParent(parent)
        attachWindows()
    }

    private fun attachWindows() {
        windows.addView(auxiliary.view, auxiliary.params)
        var repliesMounted = false
        try {
            replyWindow.attach()
            repliesMounted = true
            windows.addView(controls, controlParams)
        }
        catch (error: Exception) {
            if (repliesMounted) replyWindow.detach()
            windows.removeViewImmediate(auxiliary.view)
            throw error
        }
        attached = true
        position()
    }

    private fun detachWindows() {
        if (!attached) return
        attached = false
        windows.removeViewImmediate(controls)
        replyWindow.detach()
        windows.removeViewImmediate(auxiliary.view)
    }

    private fun xLimit() = ((screenResources.displayMetrics.widthPixels - controlParams.width) / 2).coerceAtLeast(0)

    private fun bubbleEdge() = (xLimit() - (EDGE_MARGIN * density).roundToInt()).coerceAtLeast(0)

    private fun position(height: Int = controls.height) {
        if (!attached) return
        val icon = host.state?.visiblePanel == ChatPanel.ICON
        val xLimit = xLimit()
        controlParams.x = if (icon) (bubbleX ?: bubbleEdge()).coerceIn(-xLimit, xLimit) else 0
        if (span != null) {
            val low = spanLow()
            controlParams.y = low
            controlParams.height = spanHigh() - low
            updateControlsLayout()
            placeReplies()
            return
        }
        // dragBottom 保留用户意图，只在显示时夹取；内容临时变高贴边后，收起即可回到原位。
        controlParams.y = restingY(dragBottom, height)
        if (icon) auxiliary.trackBubble(controlParams.x, controlParams.y + height / 2, ime.bottom) {
            controls.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        replyWindow.bottom = controlParams.y + height + (16 * density).roundToInt()
        updateControlsLayout()
        replyWindow.applyPosition()
    }

    private fun updateReplyVisibility(hasVisibleReplies: Boolean) =
        replyWindow.setContentVisible(hasVisibleReplies && hiddenBy.isEmpty(), attached)

    private fun hideIme() {
        auxiliary.update(FloatingAuxiliaryEvent.EDIT_ENDED)
        ime.hide()
    }

    fun dismissComposerIme() {
        if (attached && hiddenBy.isEmpty() && controls.hasWindowFocus()) hideIme()
    }

    private fun placeReplies() {
        val top = span ?: return
        replyWindow.bottom = restingY(top - cardHeight, cardHeight) + cardHeight + (16 * density).roundToInt()
        replyWindow.applyPosition()
    }

    // 卡片可停靠的最低底边与最高顶边（距屏幕底基线），即临时铺满窗口的上下沿。
    private fun spanLow() = restingY(0, 0)
    // 不能超出系统栏之间的区域，否则窗口管理器会把整窗下移，卡片随之偏低。
    private fun spanHigh() = minOf(maxOf(restingY(Int.MAX_VALUE / 2, 0), spanLow() + measured), frameHeight())
    private fun frameHeight(): Int {
        if (Build.VERSION.SDK_INT < 30) return screenResources.displayMetrics.heightPixels
        val metrics = windows.currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars())
        return metrics.bounds.height() - bars.top - bars.bottom
    }

    private fun beginSpan() {
        if (!attached || span != null) return
        cardHeight = measured
        span = dragBottom + measured
        position()
    }

    private fun endSpan() {
        val top = span ?: return
        span = null
        controlParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        if (!attached) return
        // 收回贴合内容后由 onMeasure 按新高度锚定顶边；这里先把位置放到动画终点，同一次 relayout 提交。
        controlParams.y = restingY(top - cardHeight, cardHeight)
        updateControlsLayout()
    }

    private fun maxDragBottom(height: Int = controls.height) =
        (screenResources.displayMetrics.heightPixels - ime.bottom - height - 32 * density).roundToInt().coerceAtLeast(0)

    /** 窗口底边距基线的高度：dragBottom 只在此夹取；被键盘遮挡时抬到刚好露出。 */
    private fun restingY(drag: Int, height: Int): Int {
        val margin = (10 * density).roundToInt()
        val browser = if (host.state?.chrome?.browserBarVisible == true)
            (com.ririv.infinity.viewportchrome.ViewportChromeCoordinator.BROWSER_BAR_HEIGHT_DP * density).roundToInt() else 0
        return floatingWindowBottom(drag, maxDragBottom(height), ime.bottom, margin, ime.rise, browser)
    }

    /** 气泡松手后吸附到最近的左右边缘，带轻微回弹，避免停在屏幕中间遮挡下层内容。 */
    private fun snapBubble() {
        snapping?.cancel()
        val from = controlParams.x
        val edge = bubbleEdge()
        val to = if (from < 0) -edge else edge
        if (from == to) return
        snapping = ValueAnimator.ofInt(from, to).apply {
            duration = (180 + abs(to - from) / density * .4f).toLong().coerceAtMost(360)
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                bubbleX = it.animatedValue as Int
                position()
            }
            start()
        }
    }

    /** 收起时保持窗口不动，先缩向气泡将出现的位置，再切换形态。 */
    private fun collapse(done: () -> Unit) {
        endSpan()
        val bubble = (FLOATING_CHAT_BUBBLE_SIZE_DP * density).roundToInt()
        val limit = (screenResources.displayMetrics.widthPixels - bubble) / 2
        val toX = (bubbleX ?: (limit - (EDGE_MARGIN * density).roundToInt())).coerceIn(-limit, limit)
        // 收起后顶边锚定会把卡片与气泡的高度差加回 dragBottom，气泡回到展开前的位置。
        val toY = restingY(dragBottom + controls.height - bubble, bubble)
        panelTransition.collapse(toX, toY, done)
    }

    private fun editing() {
        host.onComposerFocus(true)
        if (controlParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0) return
        controlParams.flags = controlParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        updateControlsLayout()
        auxiliary.update(FloatingAuxiliaryEvent.EDIT_STARTED)
    }

    /** 隐藏原因可以叠加：自动化操作期间与 App 自身在前台时都不显示，全部解除后才恢复。 */
    enum class HideReason { AUTOMATION, APP_FOREGROUND }
    private val hiddenBy = mutableSetOf<HideReason>()
    private var shownFlags = 0
    private var shownAlpha = 1f

    fun hide(reason: HideReason) {
        check(attached)
        if (!hiddenBy.add(reason) || hiddenBy.size > 1) return
        shownFlags = controlParams.flags
        shownAlpha = controlParams.alpha
        auxiliary.update(FloatingAuxiliaryEvent.RESET)
        controls.visibility = View.INVISIBLE
        replyWindow.setInAppWindowVisible(false)
        controlParams.flags = shownFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        controlParams.alpha = 0f
        updateControlsLayout()
        updateReplyVisibility(hasVisibleReplies = false)
    }

    fun unhide(reason: HideReason) {
        if (!hiddenBy.remove(reason) || hiddenBy.isNotEmpty() || !attached) return
        // 恢复后不抢回下层 App 的焦点；用户再次点聊天输入框时才进入编辑。
        controlParams.flags = shownFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        controlParams.alpha = shownAlpha
        updateControlsLayout()
        updateReplyVisibility(host.state?.replies?.visible?.isNotEmpty() == true)
        if (!panelTransition.awaitingLayout) controls.visibility = View.VISIBLE
        replyWindow.setInAppWindowVisible(true)
    }

    fun suspendForAutomation(): AutoCloseable {
        hide(HideReason.AUTOMATION)
        return AutoCloseable { unhide(HideReason.AUTOMATION) }
    }

    fun requireAutomationHidden() {
        check(attached && controls.windowVisibility != View.VISIBLE &&
            replyWindow.isHiddenForAutomation() && auxiliary.view.windowVisibility != View.VISIBLE
        ) {
            "聊天悬浮窗口尚未隐藏，拒绝截取或操作被遮挡的主屏"
        }
    }

    private fun viewing() {
        host.onComposerFocus(false)
        controls.clearFocus()
        controlParams.flags = controlParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (attached) updateControlsLayout()
        auxiliary.update(FloatingAuxiliaryEvent.EDIT_ENDED)
    }

    @Composable private fun Controls() {
        val state = host.state ?: return
        val chrome = host.chrome.state.collectAsState().value
        SideEffect {
            state.chrome = if (windowTarget is ChatWindowTarget.InApp && chrome is com.ririv.infinity.viewportchrome.ViewportChromeState.Browser &&
                (state.config.thread as? FloatingConversation.Thread)?.id == chrome.scope.value) chrome else
                com.ririv.infinity.viewportchrome.ViewportChromeState.Inactive
            if (attached) position()
        }
        val colors = state.config.colors
        val unselected = state.config.thread == FloatingConversation.Unselected
        // 每次展开都回到输入态；只有尚未选择会话时才直接打开会话列表。在组合期重置，首帧即为最终内容。
        var choosing by remember(state, state.visiblePanel, unselected) { mutableStateOf(unselected) }
        var query by remember(state, state.visiblePanel) { mutableStateOf("") }
        var shownPanel by remember(state) { mutableStateOf<ChatPanel?>(null) }
        // 形态切换时在绘制前改窗口宽度，并隐藏过渡帧，等新尺寸布局完、位置就绪后再显示，避免窄卡片与跳动。
        SideEffect {
            if (shownPanel == state.visiblePanel) return@SideEffect
            val first = shownPanel == null
            shownPanel = state.visiblePanel
            if (state.visiblePanel == ChatPanel.ICON) { viewing(); state.reading = false }
            else auxiliary.update(FloatingAuxiliaryEvent.BUBBLE_LEFT)
            val fromX = controlParams.x
            val fromY = controlParams.y
            controlParams.width = if (state.visiblePanel == ChatPanel.ICON)
                (FLOATING_CHAT_BUBBLE_SIZE_DP * density).roundToInt()
                else ((screenResources.displayMetrics.widthPixels / density - 24).coerceAtMost(768f) * density).roundToInt()
            if (!first) panelTransition.reveal(fromX, fromY)
            if (attached) position()
        }
        val icon = state.visiblePanel == ChatPanel.ICON
        val move = Modifier.pointerInput(state, icon) {
            detectDragGestures(
                onDragStart = {
                    snapping?.cancel()
                    endSpan()
                    if (icon && hiddenBy.isEmpty()) auxiliary.update(FloatingAuxiliaryEvent.DRAG_STARTED)
                },
                onDragEnd = {
                    if (icon) {
                        val close = auxiliary.isCloseTargetHot
                        auxiliary.update(FloatingAuxiliaryEvent.DRAG_ENDED)
                        if (close) host.dismissExternal() else snapBubble()
                    }
                },
                onDragCancel = {
                    if (icon) {
                        auxiliary.update(FloatingAuxiliaryEvent.DRAG_ENDED)
                        snapBubble()
                    }
                },
            ) { change, amount ->
                change.consume()
                if (icon) bubbleX = ((bubbleX ?: bubbleEdge()) + amount.x.roundToInt()).coerceIn(-xLimit(), xLimit())
                dragBottom = dragBottom.coerceIn(0, maxDragBottom()) - amount.y.roundToInt()
                position()
            }
        }
        if (icon) {
            val waiting = state.config.attention as? FloatingAttention.Waiting
            val spinning = waiting == null && state.activity == ChatActivity.RUNNING
            val rotation = if (spinning)
                rememberInfiniteTransition(label = "external-running").animateFloat(0f, 360f,
                    infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "rotation").value
                else 0f
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                // 点击展开卡片，长按进入 App，拖到底部关闭目标关闭。
                NativeControlButton(waiting?.label ?: state.config.labels.getString("open"),
                    modifier = Modifier.size(FLOATING_CHAT_BUBBLE_SIZE_DP.dp).then(move)
                        .background(colors.glass, RoundedCornerShape((FLOATING_CHAT_BUBBLE_SIZE_DP / 2).dp)), onLongClick = {
                    controls.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    host.returnChat(state)
                }, onClick = {
                    host.revealChat(state)
                }) {
                    val symbol = when {
                        waiting != null -> "clock"
                        spinning -> "loader"
                        else -> "message"
                    }
                    NativeIcon(symbol, if (waiting != null) state.config.pendingColor else colors.text,
                        Modifier.size(24.dp).graphicsLayer { rotationZ = rotation })
                    if (waiting == null && state.activity == ChatActivity.UNREAD) Box(Modifier.align(Alignment.TopEnd).size(8.dp)
                        .background(colors.accent, RoundedCornerShape(4.dp)))
                }
            }
        } else Column(Modifier.fillMaxWidth().layout { measurable, constraints ->
            val card = measurable.measure(constraints.copy(minHeight = 0))
            val top = span
            // 只有窗口确已铺满（约束高度等于临时高度）才在窗口内定位，否则贴顶，避免窗口尺寸未生效的那一帧错位。
            val spanned = top != null && constraints.maxHeight == controlParams.height
            layout(card.width, if (spanned) constraints.maxHeight else card.height) {
                if (top == null) return@layout card.place(0, 0)
                if (card.height != cardHeight) {
                    cardHeight = card.height
                    placeReplies()
                }
                val bottomGap = restingY(top - card.height, card.height) - controlParams.y
                card.place(0, if (spanned) (constraints.maxHeight - bottomGap - card.height).coerceAtLeast(0) else 0)
            }
        }) {
            FloatingChatCard(
                state = state,
                context = context,
                host = host,
                choosing = choosing,
                setChoosing = { beginSpan(); choosing = it },
                query = query,
                setQuery = { query = it },
                move = move,
                composer = composer,
                onResizeAnimationStart = ::beginSpan,
                onResizeAnimationEnd = ::endSpan,
                onMinimize = { collapse { host.requestPanel(state, ChatPanel.ICON) } },
            )
        }
    }

    override fun close() {
        snapping?.cancel()
        auxiliary.cancelFade()
        touchAreas.close()
        detachWindows()
        content.close()
    }
}

private const val EDGE_MARGIN = 8
