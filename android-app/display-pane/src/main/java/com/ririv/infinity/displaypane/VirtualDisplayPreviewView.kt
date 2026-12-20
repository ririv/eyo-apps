package com.ririv.infinity.displaypane

import android.content.Context
import android.os.SystemClock
import android.text.InputType
import android.graphics.Rect
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.ririv.infinity.guibridge.WaylandKeyboardRequest
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat

private const val WEB_EDITOR_FOCUS_DEADLINE_MS = 180L
private const val WEB_EDITOR_FOCUS_INTERVAL_MS = 16L

internal enum class PreviewEditorFocusTiming { IMMEDIATE, AFTER_WEB_RENDERER, CLIENT_REQUEST }

/** 主窗口中的呈现与输入代理，编辑连接仍属于虚拟屏中的真实编辑 View。 */
internal class VirtualDisplayPreviewView(
    context: Context,
    private val onEditorFocus: (Boolean) -> Unit = {},
    private val onImeInset: (Int) -> Unit = {},
    private val onRevealEditor: () -> Unit = {},
    private val windows: PaneWindowHost? = null,
    private val editorFocusTiming: PreviewEditorFocusTiming = PreviewEditorFocusTiming.IMMEDIATE,
    private val content: () -> View?,
) : TextureView(context) {
    private class KeyboardRequest(val x: Float, val y: Float)
    private val keyboardTouchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private sealed interface InsetsDelivery {
        data object Direct : InsetsDelivery
        data class Animated(val animation: WindowInsetsAnimationCompat,
            val target: WindowInsetsCompat? = null) : InsetsDelivery
    }
    private var keyboardRequest: KeyboardRequest? = null
    private var insetsDelivery: InsetsDelivery = InsetsDelivery.Direct
    private var imeBottom = 0
    init {
        isFocusableInTouchMode = true
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            // 系统先派发动画终值，再派发逐帧进度；不能提前把终值交给网页。
            when (val delivery = insetsDelivery) {
                InsetsDelivery.Direct -> updateInsets(insets)
                is InsetsDelivery.Animated -> insetsDelivery = delivery.copy(target = insets)
            }
            insets
        }
        ViewCompat.setWindowInsetsAnimationCallback(this,
            object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        insetsDelivery = InsetsDelivery.Animated(animation)
                    }
                }
                override fun onProgress(insets: WindowInsetsCompat,
                    runningAnimations: MutableList<WindowInsetsAnimationCompat>): WindowInsetsCompat {
                    updateInsets(insets)
                    return insets
                }
                override fun onEnd(animation: WindowInsetsAnimationCompat) {
                    val delivery = insetsDelivery
                    if (delivery is InsetsDelivery.Animated && delivery.animation === animation) {
                        insetsDelivery = InsetsDelivery.Direct
                        delivery.target?.let(::updateInsets)
                    }
                }
            })
    }

    private fun updateInsets(insets: WindowInsetsCompat) {
        imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        reportEditorFocus()
    }

    private fun reportEditorFocus() {
        val editing = hasFocus() && hasWindowFocus() && onCheckIsTextEditor()
        onEditorFocus(editing)
        // 原生地址栏或聊天持有键盘时，离屏网页必须收到零遮挡。
        onImeInset(if (editing) imeBottom else 0)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            requestFocus()
            if (editorFocusTiming != PreviewEditorFocusTiming.CLIENT_REQUEST) {
                keyboardRequest = KeyboardRequest(event.x, event.y)
            }
        }
        val handled = if (windows == null) content()?.dispatchTouchEvent(event) == true else windows.touch(event)
        val request = keyboardRequest ?: return handled
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
            kotlin.math.abs(event.x - request.x) > keyboardTouchSlop ||
            kotlin.math.abs(event.y - request.y) > keyboardTouchSlop
        ) {
            keyboardRequest = null
            return handled
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            if (editorFocusTiming == PreviewEditorFocusTiming.AFTER_WEB_RENDERER) {
                // WebView 的编辑状态由渲染进程异步更新，不与绘制回调绑定。
                val deadline = SystemClock.uptimeMillis() + WEB_EDITOR_FOCUS_DEADLINE_MS
                postDelayed({ observeWebEditor(request, deadline) }, WEB_EDITOR_FOCUS_INTERVAL_MS)
            } else {
                completeKeyboardRequest(request)
            }
        }
        return handled
    }

    private fun observeWebEditor(request: KeyboardRequest, deadline: Long) {
        if (keyboardRequest !== request) return
        when {
            !isAttachedToWindow || !hasFocus() || !hasWindowFocus() -> keyboardRequest = null
            onCheckIsTextEditor() || SystemClock.uptimeMillis() >= deadline -> completeKeyboardRequest(request)
            else -> postDelayed({ observeWebEditor(request, deadline) }, WEB_EDITOR_FOCUS_INTERVAL_MS)
        }
    }

    private fun completeKeyboardRequest(request: KeyboardRequest) {
        if (keyboardRequest !== request) return
        keyboardRequest = null
        showFocusedEditorKeyboard()
    }

    fun onClientKeyboardRequest(request: WaylandKeyboardRequest) {
        if (!isAttachedToWindow || !hasFocus() || !hasWindowFocus()) return
        when (request) {
            WaylandKeyboardRequest.SHOW -> showFocusedEditorKeyboard()
            WaylandKeyboardRequest.HIDE -> {
                reportEditorFocus()
                context.getSystemService(InputMethodManager::class.java).apply {
                    hideSoftInputFromWindow(windowToken, 0)
                    restartInput(this@VirtualDisplayPreviewView)
                }
            }
        }
    }

    private fun showFocusedEditorKeyboard() {
        if (!isAttachedToWindow || !hasFocus() || !hasWindowFocus()) return
        reportEditorFocus()
        if (!onCheckIsTextEditor()) return
        if (imeBottom > 0) onRevealEditor()
        // Chromium 的离屏 View 不能请求主屏键盘；由持有主窗口焦点的代理刷新连接并显示。
        context.getSystemService(InputMethodManager::class.java).apply {
            restartInput(this@VirtualDisplayPreviewView)
            showSoftInput(this@VirtualDisplayPreviewView, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        if (!gainFocus) {
            keyboardRequest = null
            onEditorFocus(false)
            onImeInset(0)
        }
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // 应用内聊天是独立窗口，主窗口失焦不一定使这个 View 丢失内部焦点。
        reportEditorFocus()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        if (windows == null) content()?.dispatchGenericMotionEvent(event) == true else windows.generic(event)

    override fun onHoverEvent(event: MotionEvent): Boolean =
        onGenericMotionEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 系统返回由真实宿主分流，不能让离屏 Presentation 当作返回键而自行关闭。
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        return if (windows == null) content()?.dispatchKeyEvent(event) == true else windows.key(event)
    }

    private fun editor(): View? = (if (windows == null) content() else windows.editorRoot)?.let { it.findFocus() ?: it }

    override fun onCheckIsTextEditor(): Boolean = editor()?.onCheckIsTextEditor() == true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val target = editor() ?: return null
        val connection = target.onCreateInputConnection(outAttrs) ?: return null
        if (outAttrs.inputType != InputType.TYPE_NULL) post {
            if (hasFocus() && hasWindowFocus() && editor() === target) reportEditorFocus()
        }
        return connection
    }

    override fun checkInputConnectionProxy(view: View): Boolean {
        if (!hasFocus()) return false
        val root = content() ?: return false
        var current: View? = view
        while (current != null) {
            if (current === root) return true
            current = current.parent as? View
        }
        // WebView 可以拥有独立的内部输入代理，不一定是普通子 View。
        return editor()?.checkInputConnectionProxy(view) == true
    }

    fun onEditorFocusChanged() {
        reportEditorFocus()
        if (hasFocus()) context.getSystemService(InputMethodManager::class.java).restartInput(this)
    }
}
