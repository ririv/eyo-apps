package com.ririv.infinity.displaypane

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager

internal interface PaneWindowHost {
    val editorRoot: View?
    fun ensure(context: Context, display: Display, createRoot: (Context) -> View)
    fun touch(event: MotionEvent): Boolean
    fun generic(event: MotionEvent): Boolean
    fun key(event: KeyEvent): Boolean
    fun back(): Boolean
    fun close()
}

internal class PresentationPaneWindow : PaneWindowHost {
    private var window: Presentation? = null
    private var input: PaneWindowInput? = null
    override val editorRoot get() = input?.editorRoot ?: window?.window?.decorView

    override fun ensure(context: Context, display: Display, createRoot: (Context) -> View) {
        window?.let { if (it.isShowing && it.window?.decorView?.isAttachedToWindow == true) return else it.dismiss() }
        val created = object : Presentation(context, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {
            override fun onCreate(savedInstanceState: android.os.Bundle?) {
                super.onCreate(savedInstanceState)
                setContentView(createRoot(this.context))
            }
        }
        created.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        window = created
        created.show()
        created.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            input = PaneWindowInput(display.displayId, requireNotNull(created.window).decorView)
        }
    }

    override fun touch(event: MotionEvent) = input?.touch(event) ?: (editorRoot?.dispatchTouchEvent(event) == true)
    override fun generic(event: MotionEvent) = input?.generic(event) ?: (editorRoot?.dispatchGenericMotionEvent(event) == true)
    override fun key(event: KeyEvent) = input?.key(event) ?: (editorRoot?.dispatchKeyEvent(event) == true)
    override fun back() = input?.back() == true
    override fun close() { input = null; window?.dismiss(); window = null }
}
