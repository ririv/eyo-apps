package com.ririv.infinity.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Message
import android.os.RemoteException
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.Window
import android.widget.FrameLayout
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.ririv.infinity.BuildConfig
import com.ririv.infinity.androidviewinput.WindowFocusTouchHandoff
import com.ririv.infinity.agentviewport.AgentBrowserAddressOverlay
import com.ririv.infinity.agentviewport.AgentBubbleBorderColor
import com.ririv.infinity.agentviewport.AgentBubbleBorderWidth
import com.ririv.infinity.agentviewport.AgentBubbleCornerRadius
import com.ririv.infinity.agentviewport.AgentBrowserWindowAction
import com.ririv.infinity.agentviewport.AgentBrowserWindowGesture
import com.ririv.infinity.agentviewport.AgentBrowserWindowControls
import com.ririv.infinity.agentviewport.AgentBrowserWindowProjection
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.BrowserViewportZoomDirection
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentWindowCorner
import com.ririv.infinity.agentviewport.LiveViewportZoomEasing
import com.ririv.infinity.agentviewport.ViewportZoomMillis
import com.ririv.infinity.agentviewport.browserWindowResizeCorner
import com.ririv.infinity.browserdriver.BrowserSessionId
import com.ririv.infinity.displaypane.BrowserPageLayout
import com.ririv.infinity.displaypane.BrowserLiveDisplay
import com.ririv.infinity.displaypane.RetainedBrowserPage
import com.ririv.infinity.displaypane.WebViewPaneState
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

/** The browser process owns both layers, attached to the chat Activity's real window. */
internal class BrowserPresentedWindow(service: Context, val parent: BrowserWindowParent) : AutoCloseable {
    private val context = parent.context(service)
    private val pageContext = parent.pageContext(context)
    private val visualDialog = ComponentDialog(context, com.ririv.infinity.R.style.BrowserHostVisualWindow)
    private val window = checkNotNull(visualDialog.window)
    private val inputTouch = WindowFocusTouchHandoff()
    var isClosed = false
        private set
    private lateinit var content: BrowserContentFrame
    private lateinit var renderLayer: FrameLayout
    private lateinit var visualFrame: BrowserWindowFrame
    private lateinit var inputDialog: ComponentDialog
    private lateinit var browserFrame: BrowserWindowFrame
    private lateinit var toolbarView: ComposeView
    private lateinit var chromeView: BrowserChromeFrame
    private var chromeOriginInWindow by mutableStateOf(IntOffset.Zero)
    private data class Attachment(val page: RetainedBrowserPage, val display: BrowserLiveDisplay,
        val state: AutoCloseable, val frames: Job)
    private var attached: Attachment? = null
    private var projection by mutableStateOf<BrowserHostWindow.Presentation?>(null)
    private var pageState by mutableStateOf<WebViewPaneState?>(null)
    private var firstDraw: AutoCloseable? = null
    private var requestedSize: Size? = null
    private var renderedSize: Size? = null
    private var reportedFrame: Pair<String, Size>? = null
    private data class ChatParent(val presentation: BrowserHostWindow.Presentation, val token: IBinder)
    private var chatParent: ChatParent? = null
    private sealed interface Motion {
        val zoom: BrowserLiveZoom
        data class Preparing(override val zoom: BrowserLiveZoom) : Motion
        data class Moving(override val zoom: BrowserLiveZoom, var progress: Float = 0f) : Motion
        class Settling(override val zoom: BrowserLiveZoom) : Motion
    }
    private var motion: Motion? = null
    private var completedZoom: BrowserLiveZoom? = null
    private var zoomAnimator: ValueAnimator? = null
    private var moving by mutableStateOf(false)
    // 动画结束后先回报输入窗尺寸；直到主进程撤掉转场投影，旧状态仍是「仅预览」。
    private val previewExpansionPending get() =
        projection?.chrome?.transition?.direction == BrowserViewportZoomDirection.EXPAND_PREVIEW

    init {
        content = BrowserContentFrame(context)
        renderLayer = FrameLayout(context)
        chromeView = BrowserChromeFrame(context) { projection?.chrome }.apply { visibility = View.INVISIBLE }
        visualFrame = object : BrowserWindowFrame(context, { null }, {}) {
            override fun onConfigurationChanged(newConfig: Configuration) {
                super.onConfigurationChanged(newConfig)
                placeFixedVisualWindow()
            }
        }.apply {
            addView(renderLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(chromeView, FrameLayout.LayoutParams(0, 0))
            visibility = View.INVISIBLE
        }
        bindWindow(window, "InfinityBrowserVisual", WindowManager.LayoutParams.TYPE_APPLICATION, parent.activity)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        setWindowOpacity(0f)
        window.setWindowAnimations(0)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        visualDialog.setCanceledOnTouchOutside(false)
        visualDialog.setContentView(visualFrame)
        placeFixedVisualWindow()
        visualFrame.viewTreeObserver.addOnPreDrawListener { updateZoomFrame(); true }
        browserFrame = BrowserWindowFrame(context, { projection?.chrome }) { action ->
            projection?.let { publishWindowAction(it, action) }
        }.apply {
            dispatchChromeTouch = chromeView::dispatchFromInput
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            toolbarView = ComposeView(context).apply {
                setContent {
                    val visible = this@BrowserPresentedWindow.projection
                    val current = pageState
                    val toolbar = visible?.toolbar
                    if (!moving && visible != null && current != null && toolbar != null) {
                        val settings by visible.page.settings.collectAsState()
                        AgentBrowserAddressOverlay(AgentViewportThreadId(visible.session.value), current, toolbar,
                            settings, onSettingsChange = { selected ->
                                visible.page.setSettings(selected)
                                prepareCanvas(visible.page)
                            }, onCommand = visible.page::command)
                    }
                }
            }
            addView(toolbarView, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
        browserFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateZoomFrame()
            fitAndReportFrame()
        }
        inputDialog = object : ComponentDialog(context, android.R.style.Theme_Material_Light_Dialog_NoActionBar) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (previewExpansionPending) return true
                if (inputTouch.defer(event) {
                        val input = checkNotNull(window)
                        val yielding = content.interaction == BrowserHostWindow.Interaction.INTERACTIVE &&
                            input.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0
                        if (yielding) input.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                        yielding
                    }) return true
                return super.dispatchTouchEvent(event)
            }

            override fun onWindowFocusChanged(hasFocus: Boolean) {
                super.onWindowFocusChanged(hasFocus)
                if (hasFocus) inputTouch.deliver { super.dispatchTouchEvent(it) }
            }
        }.apply {
            setContentView(browserFrame)
            setCanceledOnTouchOutside(false)
            checkNotNull(window).apply {
                bindWindow(this, "InfinityBrowserInput", WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG, null)
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setWindowAnimations(0)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
        // 控件和网页画在固定的同一层；系统输入窗只负责命中、焦点与输入法。
        chromeView.addView(ComposeView(context).apply {
            setContent {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides inputDialog) {
                    val current = projection
                    val chrome = current?.chrome
                    if (!moving && current != null && chrome != null) {
                        AgentBrowserWindowControls(chrome, chromeOriginInWindow, chromeView::rootToScreen, chromeView::setMenuHitBounds) {
                            publishWindowAction(current, it)
                        }
                    }
                }
            }
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        inputDialog.onBackPressedDispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (previewExpansionPending) return
                if (ViewCompat.getRootWindowInsets(content)?.isVisible(WindowInsetsCompat.Type.ime()) == true) {
                    androidx.core.view.WindowCompat.getInsetsController(checkNotNull(inputDialog.window), content)
                        .hide(WindowInsetsCompat.Type.ime())
                    return
                }
                val presentation = projection ?: return
                // 返回和黄灯发同一个请求；等主进程确认恢复入口后再隐藏窗口。
                publishWindowAction(presentation, AgentBrowserWindowAction.Layout(AgentViewportLayout.MINIMIZED))
            }
        })
    }

    private fun bindWindow(target: Window, title: String, type: Int, owner: IBinder?) {
        target.setType(type)
        target.attributes = target.attributes.apply {
            token = owner
            setTitle(title)
            flags = flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        }
    }

    fun present(state: BrowserHostWindow.Presentation) {
        check(!isClosed)
        val previous = projection
        projection = state
        if (!visualDialog.isShowing) {
            visualDialog.show()
            placeFixedVisualWindow()
        }
        val frame = state.boundsInDisplay
        visualFrame.setBackgroundColor(state.chrome?.surfaceColor ?: Color.BLACK)
        content.interaction = state.interaction
        if (previous?.request != state.request || state.chrome?.layout != AgentViewportLayout.WINDOWED) {
            inputDialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        if (attached?.page !== state.page) {
            detachPage()
            setWindowOpacity(0f)
            val display = state.page.createLiveDisplay(context, pageContext)
            content.addView(display.inputView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            renderLayer.addView(display.outputView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            attached = Attachment(state.page, display, state.page.observeState { pageState = it }, observeFrames(display))
        }
        val zoom = state.chrome?.transition?.let {
            BrowserLiveZoom(it.from.asIntRect(), frame.asIntRect(), it.direction)
        }
        if (zoom != null) {
            if (zoom != completedZoom && motion?.zoom != zoom) beginZoom(state, zoom)
        } else {
            if (motion != null) clearMotion()
            completedZoom = null
            when (state.chrome?.gesture) {
                is AgentBrowserWindowGesture.Resizing -> {
                    // 缩放中只变换现有纹理和外框，不等待系统重新布局或网页重排。
                    drawVisualFrame(dragVisibleFrame(frame.asIntRect()), windowedFraction = 1f, fitCanvas = true)
                }
                AgentBrowserWindowGesture.MovingPreview -> {
                    // 输入窗留在起点接收这一串事件。松手后再对齐到移动后的画面，避免拖动时反复 relayout。
                    drawVisualFrame(dragVisibleFrame(frame.asIntRect()), windowedFraction = 1f,
                        fitCanvas = state.page.settings.value.layout == BrowserPageLayout.FIXED)
                }
                null -> {
                    // 松手后才提交最终触摸边界和网页尺寸；等输入窗对齐前保留上一帧画面。
                    applyWindowFrame(frame.asIntRect())
                    prepareCanvas(state.page)
                }
            }
            showChromeAfterLayout()
        }
        updateChatParent(state)
    }

    fun yieldInputToChat(session: BrowserSessionId, request: String) {
        val current = projection ?: return
        if (current.session == session && current.request == request && current.chrome?.layout == AgentViewportLayout.WINDOWED) {
            // 不拆窗口，也不换画面；下一次点进小窗由同一个系统窗口接收。
            inputDialog.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    private fun observeFrames(display: BrowserLiveDisplay) = visualDialog.lifecycleScope.launch {
        display.presentedCanvasSize.collect { size ->
            if (attached?.display === display) {
                renderedSize = size
                browserFrame.invalidate()
                fitAndReportFrame()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun placeFixedVisualWindow() {
        // Decor 安装后才固定屏幕边界；浮动主题原先会把尺寸改回 WRAP_CONTENT。
        val wm = context.getSystemService(WindowManager::class.java)
        val displaySize = Point().also { wm.defaultDisplay.getRealSize(it) }
        positionWindow(window, IntRect(0, 0, displaySize.x, displaySize.y))
    }

    private fun applyWindowFrame(frame: IntRect) {
        val input = checkNotNull(inputDialog.window)
        if (!inputDialog.isShowing) {
            val owner = window.decorView.windowToken
            if (owner == null) {
                visualFrame.post {
                    val current = projection ?: return@post
                    applyWindowFrame((motion as? Motion.Preparing)?.zoom?.from ?: current.boundsInDisplay.asIntRect())
                }
                return
            }
            input.attributes = input.attributes.apply { token = owner }
        }
        positionWindow(input, frame)
        if (!inputDialog.isShowing) inputDialog.show()
    }

    private fun positionWindow(window: Window, frame: IntRect) {
        val attributes = window.attributes
        if (attributes.x == frame.left && attributes.y == frame.top &&
            attributes.width == frame.width && attributes.height == frame.height) return
        attributes.gravity = Gravity.TOP or Gravity.LEFT
        attributes.x = frame.left
        attributes.y = frame.top
        attributes.width = frame.width
        attributes.height = frame.height
        attributes.flags = attributes.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        // 工作区已经扣过安全区，窗口不能再以状态栏下沿为原点。
        if (Build.VERSION.SDK_INT >= 30) {
            attributes.setFitInsetsTypes(0)
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.attributes = attributes
    }

    private fun beginZoom(state: BrowserHostWindow.Presentation, zoom: BrowserLiveZoom) {
        clearMotion()
        firstDraw?.close()
        reportedFrame = null
        moving = true
        // 窗口过渡时先收起控件；它们只会在固定画面层的目标外框里再次出现。
        toolbarView.visibility = View.INVISIBLE
        chromeView.visibility = View.INVISIBLE
        motion = Motion.Preparing(zoom)
        if (!inputDialog.isShowing) applyWindowFrame(zoom.from)
        if (requestedSize == null) prepareCanvas(state.page, zoom.from)
        if (zoom.minimizes) inputDialog.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        updateZoomFrame()
        visualFrame.invalidate()
        traceZoom("requested", zoom.from)
    }

    private val windowOrigin = IntArray(2)

    private fun updateZoomFrame() {
        val state = projection ?: return
        val phase = motion ?: return
        if (visualFrame.width == 0 || visualFrame.height == 0) return
        val progress = when (phase) {
            is Motion.Preparing -> 0f
            is Motion.Moving -> phase.progress
            is Motion.Settling -> 1f
        }
        val visual = phase.zoom.visualFrame(progress)
        visualFrame.alpha = phase.zoom.visualAlpha(progress)
        drawVisualFrame(visual, phase.zoom.windowedFraction(progress), fitCanvas = true)
        when (phase) {
            is Motion.Preparing -> if (renderedSize == requestedSize && renderedSize != null) {
                val running = Motion.Moving(phase.zoom)
                motion = running
                setWindowOpacity(1f)
                traceZoom("started", visual)
                zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = ViewportZoomMillis.toLong()
                    interpolator = android.animation.TimeInterpolator(LiveViewportZoomEasing::transform)
                    addUpdateListener {
                        running.progress = it.animatedValue as Float
                        visualFrame.invalidate()
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (motion !== running) return
                            motion = Motion.Settling(running.zoom)
                            // 收起只动实时纹理，不能让输入窗或网页画布缩成标题栏图标大小。
                            if (!running.zoom.minimizes) applyWindowFrame(running.zoom.to)
                            visualFrame.invalidate()
                        }
                    })
                    start()
                }
            }
            is Motion.Moving -> Unit
            is Motion.Settling -> {
                if (phase.zoom == completedZoom) return
                if (phase.zoom.minimizes) {
                    completedZoom = phase.zoom
                    // 主进程收到末帧才隐藏窗口；期间聊天在透明背景下显示。
                    publishPresentedFrame(state, Size(visual.width, visual.height)) {
                        motion === phase && completedZoom == phase.zoom
                    }
                    traceZoom("minimized", visual)
                } else if (inputMatches(phase.zoom.to)) {
                    completedZoom = phase.zoom
                    clearMotion()
                    prepareCanvas(state.page)
                    showChromeAfterLayout()
                    updateChatParent(state)
                    traceZoom("settled", visual)
                }
            }
        }
    }

    private fun clearMotion() {
        motion = null
        zoomAnimator?.cancel()
        zoomAnimator = null
        moving = false
        visualFrame.alpha = 1f
        if (::inputDialog.isInitialized) inputDialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    }

    private fun showChromeAfterLayout() {
        if (moving || previewExpansionPending || chromeView.visibility == View.VISIBLE) return
        visualFrame.postOnAnimation {
            // 跨进程确认可能晚一帧；提前挂控件会重建已经淡出的「仅预览」提示。
            if (moving || previewExpansionPending || projection == null) return@postOnAnimation
            toolbarView.visibility = View.VISIBLE
            chromeView.visibility = View.VISIBLE
        }
    }

    private fun prepareCanvas(page: RetainedBrowserPage, frame: IntRect = checkNotNull(projection).boundsInDisplay.asIntRect()) {
        if (attached?.page !== page) return
        // 跟随真实窗口外框，不把键盘临时遮掉的高度传给网页。
        val size = page.updateWindowSize(Size(frame.width, frame.height))
        if (requestedSize != size) {
            requestedSize = size
            content.layoutParams = FrameLayout.LayoutParams(size.width, size.height, Gravity.TOP or Gravity.LEFT)
            renderLayer.layoutParams = FrameLayout.LayoutParams(size.width, size.height, Gravity.TOP or Gravity.LEFT)
        }
        fitAndReportFrame()
    }

    private fun fitAndReportFrame() {
        if (motion != null) return
        val state = projection ?: return
        // 迟到的输入窗布局或网页绘制回调不能覆盖正在拖动的实时画面。
        if (state.chrome?.gesture != null) return
        val canvas = requestedSize ?: return
        val width = browserFrame.width
        val height = browserFrame.height
        if (width <= 0 || height <= 0) return
        val fixed = state.page.settings.value.layout == BrowserPageLayout.FIXED
        val bounds = state.boundsInDisplay.asIntRect()
        if (!inputMatches(bounds)) return
        val visible = IntRect(bounds.left, bounds.top, bounds.right, bounds.top + height)
        val radius = if (state.chrome?.layout == AgentViewportLayout.WINDOWED) 1f else 0f
        drawVisualFrame(visible, radius, fixed)
        applyContentFit(content, canvas, IntRect(0, 0, width, height), fixed)
        // 动画等待的是窗口外框，不是网页画布。键盘可以缩短可见窗口，但不重排网页。
        val target = Size(state.boundsInDisplay.width(), state.boundsInDisplay.height())
        val imeVisible = ViewCompat.getRootWindowInsets(content)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (renderedSize != canvas || width != target.width || (height != target.height && !imeVisible)) return
        val frame = state.request to target
        if (reportedFrame == frame) return
        reportedFrame = frame
        firstDraw?.close()
        fun publishReady() {
            // 只在新的活画已经绘制时回报目标尺寸。
            publishPresentedFrame(state, target) { reportedFrame == frame }
        }
        if (window.attributes.alpha == 1f) {
            publishReady()
        } else {
            firstDraw = awaitBrowserDraw {
                if (projection?.request != state.request || reportedFrame != frame) return@awaitBrowserDraw
                setWindowOpacity(1f)
                updateChatParent(state)
                publishReady()
            }
        }
    }

    private fun publishPresentedFrame(state: BrowserHostWindow.Presentation, target: Size, isCurrent: () -> Boolean) {
        visualFrame.postOnAnimation {
            if (projection?.request != state.request || !isCurrent()) return@postOnAnimation
            publishWindowEvent(state, BrowserHostMessage.FRAME_READY) {
                putInt(BrowserHostMessage.WIDTH, target.width)
                putInt(BrowserHostMessage.HEIGHT, target.height)
            }
        }
    }

    private fun inputMatches(frame: IntRect): Boolean {
        if (!browserFrame.isAttachedToWindow) return false
        browserFrame.getLocationOnScreen(windowOrigin)
        val ime = ViewCompat.getRootWindowInsets(content)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        return windowOrigin[0] == frame.left && windowOrigin[1] == frame.top && browserFrame.width == frame.width &&
            (browserFrame.height == frame.height || ime)
    }

    private fun dragVisibleFrame(frame: IntRect): IntRect {
        val ime = ViewCompat.getRootWindowInsets(content)?.getInsets(WindowInsetsCompat.Type.ime()) ?: return frame
        if (ime.bottom == 0) return frame
        visualFrame.getLocationOnScreen(windowOrigin)
        val keyboardTop = windowOrigin[1] + visualFrame.height - ime.bottom
        return frame.copy(bottom = keyboardTop.coerceIn(frame.top + 1, frame.bottom))
    }

    private fun drawVisualFrame(frame: IntRect, windowedFraction: Float, fitCanvas: Boolean) {
        val canvas = requestedSize ?: return
        visualFrame.getLocationOnScreen(windowOrigin)
        val local = frame.translate(-IntOffset(windowOrigin[0], windowOrigin[1]))
        visualFrame.setZoomClip(local, windowedFraction)
        applyContentFit(renderLayer, canvas, local, fitCanvas)
        if (!moving) {
            chromeView.placeInVisualFrame(local)
            visualFrame.getLocationInWindow(windowOrigin)
            chromeOriginInWindow = local.topLeft + IntOffset(windowOrigin[0], windowOrigin[1])
        }
        visualFrame.visibility = View.VISIBLE
    }

    private fun applyContentFit(content: View, canvas: Size, bounds: IntRect, fitCanvas: Boolean) {
        val fit = if (fitCanvas) BrowserPageFit.calculate(canvas.width, canvas.height, bounds.width, bounds.height)
            else BrowserPageFit(1f, 0f, 0f)
        content.pivotX = 0f
        content.pivotY = 0f
        content.scaleX = fit.scale
        content.scaleY = fit.scale
        content.translationX = bounds.left + fit.x
        content.translationY = bounds.top + fit.y
    }

    private fun traceZoom(phase: String, frame: IntRect) {
        if (BuildConfig.DEBUG) Log.d("InfinityBrowserZoom", "$phase t=${android.os.SystemClock.uptimeMillis()} frame=$frame")
    }

    private fun setWindowOpacity(opacity: Float) {
        val attributes = window.attributes
        if (attributes.alpha == opacity) return
        attributes.alpha = opacity
        window.attributes = attributes
    }

    // 只隐藏系统合成层，WebView 保持正常绘制。Chromium 的状态回调不等于安卓窗口已画完这一帧。
    private fun awaitBrowserDraw(onReady: () -> Unit): AutoCloseable {
        val tree = visualFrame.viewTreeObserver
        var active = true
        var drawn = false
        val draw = object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (!active || drawn) return
                drawn = true
                visualFrame.postOnAnimation {
                    if (tree.isAlive) tree.removeOnDrawListener(this)
                    if (active) onReady()
                }
            }
        }
        tree.addOnDrawListener(draw)
        visualFrame.postInvalidateOnAnimation()
        return AutoCloseable {
            active = false
            if (!drawn && tree.isAlive) tree.removeOnDrawListener(draw)
        }
    }

    private fun publishWindowAction(presentation: BrowserHostWindow.Presentation, action: AgentBrowserWindowAction) =
        publishWindowEvent(presentation, BrowserHostMessage.WINDOW_ACTION) {
            putBundle(BrowserHostMessage.ACTION, action.encode())
        }

    private fun updateChatParent(presentation: BrowserHostWindow.Presentation?) {
        val next = presentation
            ?.takeIf { !moving && window.attributes.alpha == 1f && it.chrome?.layout == AgentViewportLayout.FULLSCREEN }
            // 聊天面板与浏览器输入窗必须同挂 Activity；Android 不允许面板继续挂在子窗口上。
            ?.let { current -> window.decorView.windowToken?.let { ChatParent(current, it) } }
        val old = chatParent
        if (old?.token == next?.token && old?.presentation?.request == next?.presentation?.request) return
        chatParent = next
        // 只共享此次可见全屏窗口的真实令牌；聊天状态和 Compose 仍留在主进程。
        old?.let { publishWindowEvent(it.presentation, BrowserHostMessage.CHAT_PARENT_DETACHED) {
            putBinder(BrowserHostMessage.PARENT_WINDOW, it.token)
        } }
        next?.let { publishWindowEvent(it.presentation, BrowserHostMessage.CHAT_PARENT_ATTACHED) {
            putBinder(BrowserHostMessage.PARENT_WINDOW, it.token)
        } }
    }

    private fun publishWindowEvent(presentation: BrowserHostWindow.Presentation, code: Int,
        fill: Bundle.() -> Unit = {}) {
        val message = Message.obtain(null, code).apply {
            data.putString(BrowserHostMessage.SESSION, presentation.session.value)
            data.putString(BrowserHostMessage.REQUEST, presentation.request)
            data.fill()
        }
        try { presentation.owner.send(message) }
        catch (error: RemoteException) { Log.w("InfinityBrowser", "聊天窗口已断开", error) }
        finally { message.recycle() }
    }

    private fun detachPage() {
        val current = attached ?: return
        attached = null
        current.frames.cancel()
        firstDraw?.close()
        firstDraw = null
        clearMotion()
        completedZoom = null
        requestedSize = null
        renderedSize = null
        reportedFrame = null
        pageState = null
        try { current.state.close() } finally { current.display.close() }
    }

    fun matches(session: BrowserSessionId, request: String? = null): Boolean =
        projection?.let { it.session == session && (request == null || it.request == request) } == true

    override fun close() {
        if (isClosed) return
        isClosed = true
        updateChatParent(null)
        projection = null
        inputTouch.clear()
        try { detachPage() } finally {
            try { inputDialog.dismiss() } finally { visualDialog.dismiss() }
        }
    }

    private class BrowserContentFrame(context: android.content.Context) : FrameLayout(context) {
        var interaction = BrowserHostWindow.Interaction.INTERACTIVE
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            if (interaction == BrowserHostWindow.Interaction.PREVIEW_ONLY) true else super.dispatchTouchEvent(event)
    }

    /** 普通网页点按和多指手势照常传给 WebView；越过阈值的单指角落拖动才接管。 */
    private open class BrowserWindowFrame(
        context: android.content.Context,
        private val currentChrome: () -> AgentBrowserWindowProjection?,
        val onAction: (AgentBrowserWindowAction) -> Unit,
    ) : FrameLayout(context) {
        var dispatchChromeTouch: ((MotionEvent) -> Boolean)? = null
        private val cornerRadius = AgentBubbleCornerRadius.value * resources.displayMetrics.density
        private val borderWidth = AgentBubbleBorderWidth.value * resources.displayMetrics.density
        private val zoomBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AgentBubbleBorderColor.toArgb()
            style = Paint.Style.STROKE
            strokeWidth = borderWidth
        }
        private var zoomClip: IntRect? = null
        private var zoomCorner = 0f

        init {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val frame = zoomClip
                    if (frame == null) outline.setRoundRect(0, 0, view.width, view.height, cornerRadius)
                    else outline.setRoundRect(frame.left, frame.top, frame.right, frame.bottom, zoomCorner)
                }
            }
        }


        fun setZoomClip(bounds: IntRect?, windowedFraction: Float) {
            val radius = cornerRadius * windowedFraction
            if (bounds == zoomClip && radius == zoomCorner) return
            zoomClip = bounds
            zoomCorner = radius
            // 由合成层裁切，WebView 的 Canvas 不接收随动画变化的 clipPath。
            clipToOutline = bounds != null
            invalidateOutline()
            invalidate()
        }

        override fun draw(canvas: Canvas) {
            super.draw(canvas)
            val frame = zoomClip ?: return
            if (zoomCorner > 0f) canvas.drawRoundRect(frame.left.toFloat(), frame.top.toFloat(),
                frame.right.toFloat(), frame.bottom.toFloat(), zoomCorner, zoomCorner, zoomBorder)
        }

        private sealed interface Resize {
            data class Candidate(val corner: AgentWindowCorner, val start: Offset) : Resize
            data object Dragging : Resize
        }

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var resize: Resize? = null

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (zoomClip != null) return true
            val point = Offset(event.rawX, event.rawY)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resize = currentChrome()?.takeIf { it.layout == AgentViewportLayout.WINDOWED }?.let {
                        browserWindowResizeCorner(width, height, event.x, event.y, resources.displayMetrics.density)
                            ?.let { corner -> Resize.Candidate(corner, point) }
                    }
                    val delivered = dispatchChildTouch(event)
                    return delivered || resize != null
                }
                MotionEvent.ACTION_MOVE -> {
                    when (val state = resize) {
                        is Resize.Candidate -> if ((point - state.start).getDistance() >= touchSlop) {
                            val cancel = MotionEvent.obtain(event)
                            try {
                                cancel.action = MotionEvent.ACTION_CANCEL
                                dispatchChildTouch(cancel)
                            } finally { cancel.recycle() }
                            resize = Resize.Dragging
                            onAction(AgentBrowserWindowAction.ResizeStart(state.corner, state.start))
                            onAction(AgentBrowserWindowAction.ResizeMove(point))
                            return true
                        }
                        Resize.Dragging -> {
                            onAction(AgentBrowserWindowAction.ResizeMove(point))
                            return true
                        }
                        null -> Unit
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    val dragging = resize == Resize.Dragging
                    resize = null
                    if (dragging) {
                        onAction(AgentBrowserWindowAction.ResizeEnd(event.actionMasked == MotionEvent.ACTION_UP))
                        return true
                    }
                }
            }
            return dispatchChildTouch(event)
        }

        private fun dispatchChildTouch(event: MotionEvent): Boolean =
            dispatchChromeTouch?.invoke(event) == true || super.dispatchTouchEvent(event)
    }

    /** 透明 Compose 层的命中区只覆盖把柄和窗口按钮。 */
    private class BrowserChromeFrame(context: android.content.Context,
        val projection: () -> AgentBrowserWindowProjection?) : FrameLayout(context) {
        private var accepted = false
        private var menuBounds: IntRect? = null
        private var menuActive = false
        private val screenOrigin = IntArray(2)

        fun rootToScreen(point: Offset): Offset {
            getLocationOnScreen(screenOrigin)
            return point + Offset(screenOrigin[0].toFloat(), screenOrigin[1].toFloat())
        }

        fun placeInVisualFrame(frame: IntRect) {
            val params = layoutParams
            if (params.width != frame.width || params.height != frame.height) {
                params.width = frame.width
                params.height = frame.height
                layoutParams = params
            }
            translationX = frame.left.toFloat()
            translationY = frame.top.toFloat()
        }

        fun dispatchFromInput(event: MotionEvent): Boolean {
            if (!isShown || !isAttachedToWindow || width <= 0 || height <= 0) {
                accepted = false
                return false
            }
            getLocationOnScreen(screenOrigin)
            val local = MotionEvent.obtain(event)
            try {
                // 以屏幕触点为起点：输入窗的局部坐标可能仍受 Android 自己的移动动画影响。
                local.offsetLocation(event.rawX - event.x - screenOrigin[0],
                    event.rawY - event.y - screenOrigin[1])
                return dispatchTouchEvent(local)
            } finally {
                local.recycle()
            }
        }

        fun setMenuHitBounds(bounds: IntRect, active: Boolean) {
            menuBounds = bounds
            menuActive = active
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                accepted = false
                val chrome = projection() ?: return false
                val inGrip = chrome.grip.contains(event.rawX.toInt(), event.rawY.toInt())
                val inControls = menuBounds?.contains(IntOffset(event.x.toInt(), event.y.toInt())) == true
                if (!chrome.previewOnly && !menuActive && !inGrip && !inControls) return false
                accepted = super.dispatchTouchEvent(event)
                return accepted
            }
            if (!accepted) return false
            super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) accepted = false
            return true
        }
    }
}

private fun Rect.asIntRect() = IntRect(left, top, right, bottom)
