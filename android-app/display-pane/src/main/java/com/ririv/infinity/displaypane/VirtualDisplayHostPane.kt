package com.ririv.infinity.displaypane

import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.ririv.infinity.virtualdisplay.AndroidVirtualDisplayManager
import com.ririv.infinity.browserdriver.BrowserNativeSurface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HostedWindowPolicy { PRESENTATION, ACTIVITY_DIALOGS }

/** 将现有 Pane 的 View 托管到 Android 虚拟屏，生命周期完全由宿主控制。 */
class VirtualDisplayHostPane(
    val content: DisplayPane,
    private val onEditorFocus: (Boolean) -> Unit = {},
    private val hostedImeInsets: HostedImeInsets? = null,
    private val windowPolicy: HostedWindowPolicy = HostedWindowPolicy.PRESENTATION,
    private val onPreviewWindowFocusChanged: ((Boolean) -> Unit)? = null,
) : RetainedDisplayPane {
    private sealed interface Host {
        data object Uncreated : Host
        data class Created(val manager: AndroidVirtualDisplayManager, val output: RetainedDisplayOutput) : Host
        data object Disposed : Host
    }
    private var host: Host = Host.Uncreated
    private val presented = MutableStateFlow<Size?>(null)
    override val presentedViewSize = presented.asStateFlow()
    private sealed interface Content {
        data object Empty : Content
        data class Ready(val context: MutableContextWrapper, val view: View) : Content
    }
    private var hostedContent: Content = Content.Empty
    private val windows: PaneWindowHost = PresentationPaneWindow()
    private val contentWindowOwner = Any()
    private val ownedWindows = BrowserOwnedWindows(contentWindowOwner, onTap = ::showBrowserWindowTap)
    private var outputView: VirtualDisplayPreviewView? = null
    val previewHasWindowFocus: Boolean
        get() = outputView?.let { it.isAttachedToWindow && it.hasWindowFocus() } == true
    @Volatile private var pointerLayer: PreviewPointerLayer? = null
    private enum class BrowserContactKind { TAP, DRAG }
    private data class BrowserContact(val geometryId: String, val downTime: Long, var kind: BrowserContactKind)
    private var browserContact: BrowserContact? = null
    val browserSurface: BrowserNativeSurface = object : BrowserNativeSurface {
        override val nativeWindows = ownedWindows
        override fun captureSnapshot(callback: (Bitmap?) -> Unit) = this@VirtualDisplayHostPane.captureSnapshot(callback)
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            val handled = windows.touch(event)
            showBrowserPointer(event, handled)
            return handled
        }
    }

    private fun requireHost(context: Context): Host.Created =
        when (val value = host) {
            Host.Uncreated -> AndroidVirtualDisplayManager(context.applicationContext).let { manager ->
                Host.Created(manager, RetainedDisplayOutput(manager, presented = presented))
            }.also {
                host = it
            }
            is Host.Created -> value
            Host.Disposed -> error("虚拟屏宿主已释放")
        }

    suspend fun startWithoutPreview(context: Context, size: Size, refreshRate: Float) {
        val resources = requireHost(context)
        resources.output.startWithoutPreview(size, context.resources.displayMetrics.densityDpi, refreshRate) {
            ensureWindow(context, resources.manager)
        }
    }

    private fun ensureWindow(context: Context, manager: AndroidVirtualDisplayManager) {
        val hostIme = context.getSystemService(InputMethodManager::class.java)
        windows.ensure(context, manager.requireDisplay()) { windowContext ->
            val base = when (windowPolicy) {
                HostedWindowPolicy.ACTIVITY_DIALOGS -> VirtualDisplayContentContext(windowContext,
                    context.getSystemService(android.view.WindowManager::class.java), hostIme, contentWindowOwner)
                HostedWindowPolicy.PRESENTATION -> VirtualDisplayInputContext(windowContext, hostIme)
            }
            val ready = when (val value = hostedContent) {
                Content.Empty -> MutableContextWrapper(base).let { mutable ->
                    Content.Ready(mutable, content.createView(mutable))
                }.also { hostedContent = it }
                is Content.Ready -> value.also { it.context.baseContext = base }
            }
            (ready.view.parent as? ViewGroup)?.removeView(ready.view)
            val root = FrameLayout(windowContext).apply {
                addView(ready.view, ViewGroup.LayoutParams(-1, -1))
                viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> outputView?.onEditorFocusChanged() }
            }
            hostedImeInsets?.bind(root) {
                if (android.os.Build.VERSION.SDK_INT >= 30) context.getSystemService(android.view.WindowManager::class.java)
                    .currentWindowMetrics.bounds.height() else context.resources.displayMetrics.heightPixels
            }
            root
        }
    }

    override fun createView(context: Context): View {
        val resources = requireHost(context)
        return VirtualDisplayPreviewView(context, onEditorFocus,
            onImeInset = { hostedImeInsets?.update(it) },
            onRevealEditor = { hostedImeInsets?.reveal() }, windows = windows,
            editorFocusTiming = when (content) {
                is WebViewPane -> PreviewEditorFocusTiming.AFTER_WEB_RENDERER
                is WaylandDisplayPane -> PreviewEditorFocusTiming.CLIENT_REQUEST
                else -> PreviewEditorFocusTiming.IMMEDIATE
            },
        ) {
                (hostedContent as? Content.Ready)?.view
        }.let {
            outputView = it
            (content as? WaylandDisplayPane)?.let { wayland ->
                wayland.bindPreviewPointer(it)
                wayland.onKeyboardRequest = it::onClientKeyboardRequest
            }
            bindPreviewWindowFocus(it)
            resources.output.bind(
                it,
                awaitContentLayout = (content as? WebViewPane)?.let { browser -> browser::awaitVisualLayout },
                onReady = { ensureWindow(context, resources.manager) },
            )
            PreviewPointerLayer(it, resources.output).also { layer -> pointerLayer = layer }.view
        }
    }

    /** Tracks the preview window because the virtual display's Presentation cannot receive focus. */
    private fun bindPreviewWindowFocus(preview: View) {
        val notify = onPreviewWindowFocusChanged ?: return
        notify(false)
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (outputView === preview) notify(focused && preview.isAttachedToWindow)
        }
        preview.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private var observer: ViewTreeObserver? = null

            override fun onViewAttachedToWindow(view: View) {
                observer = view.viewTreeObserver.also { it.addOnWindowFocusChangeListener(focus) }
                if (outputView === preview) notify(view.hasWindowFocus())
            }

            override fun onViewDetachedFromWindow(view: View) {
                observer?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(focus)
                observer = null
                if (outputView === preview) notify(false)
            }
        })
    }

    /** Shows feedback in preview coordinates after the content accepts an Agent event. */
    fun dispatchAgentPointer(x: Float, y: Float, pulse: Boolean, dispatch: () -> Boolean) {
        val layer = pointerLayer
        val presentation = layer?.presentationId()
        if (!dispatch()) return
        if (layer == null || presentation == null) return
        val manager = (host as? Host.Created)?.manager ?: return
        val geometry = manager.readyGeometry() ?: return
        val id = Any()
        val isValid = { manager.matchesGeometry(geometry.id) }
        layer.start(id, x, y, presentationId = presentation, isValid = isValid)
        layer.finish(id, pulse = pulse)
    }

    private fun showBrowserWindowTap(x: Float, y: Float) {
        val manager = (host as? Host.Created)?.manager ?: return
        val geometry = manager.readyGeometry() ?: return
        val layer = pointerLayer ?: return
        val normalizedX = x / geometry.info.width
        val normalizedY = y / geometry.info.height
        if (normalizedX !in 0f..1f || normalizedY !in 0f..1f) return
        val id = Any()
        layer.start(id, normalizedX, normalizedY, isValid = { manager.matchesGeometry(geometry.id) })
        layer.finish(id, pulse = true)
    }

    // BrowserNativeSurface 接收的是驱动送到虚拟屏窗口的原生触点，不包含 DOM-only 操作或用户在预览上的触摸。
    private fun showBrowserPointer(event: MotionEvent, handled: Boolean) {
        val manager = (host as? Host.Created)?.manager ?: return
        val geometry = manager.readyGeometry() ?: return
        val layer = pointerLayer ?: return
        val x = (0 until event.pointerCount).sumOf { event.getX(it).toDouble() }.toFloat() /
            (event.pointerCount * geometry.info.width)
        val y = (0 until event.pointerCount).sumOf { event.getY(it).toDouble() }.toFloat() /
            (event.pointerCount * geometry.info.height)
        if (x !in 0f..1f || y !in 0f..1f) {
            clearAgentPointer()
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            clearAgentPointer()
            if (handled) {
                val contact = BrowserContact(geometry.id, event.downTime, BrowserContactKind.TAP)
                browserContact = contact
                layer.start(contact, x, y, isValid = { manager.matchesGeometry(contact.geometryId) })
            }
            return
        }
        val contact = browserContact ?: return
        if (contact.geometryId != geometry.id || contact.downTime != event.downTime) {
            clearAgentPointer()
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                contact.kind = BrowserContactKind.DRAG
                layer.move(contact, x, y)
            }
            MotionEvent.ACTION_UP -> {
                layer.move(contact, x, y)
                layer.finish(contact, pulse = contact.kind == BrowserContactKind.TAP)
                browserContact = null
            }
            MotionEvent.ACTION_CANCEL -> clearAgentPointer()
        }
    }

    override fun clearAgentPointer() {
        browserContact = null
        pointerLayer?.clear()
    }

    override fun captureSnapshot(callback: (Bitmap?) -> Unit) {
        val output = (host as? Host.Created)?.output
        if (output != null) output.captureContent(callback) else callback(null)
    }

    override fun dispose() {
        onPreviewWindowFocusChanged?.invoke(false)
        clearAgentPointer()
        pointerLayer = null
        hostedImeInsets?.clear()
        ownedWindows.close()
        windows.close()
        (host as? Host.Created)?.output?.release()
        host = Host.Disposed
        content.dispose()
        hostedContent = Content.Empty
        outputView = null
    }

    override fun handleBack() = content.handleBack() || windows.back()
}
